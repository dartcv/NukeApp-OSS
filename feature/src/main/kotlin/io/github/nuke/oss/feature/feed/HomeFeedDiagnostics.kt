package io.github.nuke.oss.feature.feed

import io.github.nuke.oss.feature.api.FeatureScope
import io.github.nuke.oss.feature.api.after
import io.github.nuke.oss.feature.api.before
import io.github.nuke.oss.host.reflect.Members
import io.github.nuke.oss.runtime.hook.Outcome
import io.github.nuke.oss.runtime.log.Log
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method

/**
 * Anonymous home feed pagination and page-loop tracing. Video IDs live only in bounded in-memory windows and are never
 * written to the log. Routine events stay at DEBUG so they do not crowd the 500-line INFO diagnostics ring buffer;
 * when a page loop is detected, the recent anonymous event trail is flushed at INFO alongside the loop report.
 */
internal class HomeFeedDiagnostics(private val panelType: Class<*>) {
    private data class Batch(val keptSize: Int, val ids: List<String?>, val kept: Set<String>)
    private data class Page(val index: Int, val id: String)

    private val batches = ArrayDeque<Batch>()
    private val pages = ArrayDeque<Page>()
    private val recent = ArrayDeque<String>()
    private var panel = WeakReference<Any>(null)
    private var sequence = 0
    private var selections = 0
    private var sinceBatch = 0
    private var lastBatchAt = 0L
    private var lastLoopAt: Long? = null
    private val failures = mutableSetOf<String>()
    private var windowStart = System.nanoTime()
    private var reports = 0

    fun install(scope: FeatureScope, pagerSelect: Method?, pagerField: Field?) {
        observe("loading") {
            val loading = findMethod(panelType, "showLoadMoreLoading")
            scope.before(loading) {
                observe("loading") { if (home(receiver)) trace("loading seq=$sequence") }
            }
        }
        observe("error") {
            val error = findMethod(panelType, "showLoadMoreError", Exception::class.java)
            scope.before(error) {
                observe("error") {
                    if (home(receiver)) trace("error seq=$sequence type=${args[0]?.javaClass?.simpleName}")
                }
            }
        }
        observe("pager") {
            val select = checkNotNull(pagerSelect) { "PageSelected query unavailable" }
            val pager = checkNotNull(pagerField) { "No pager field of type ${select.declaringClass.name} on ${panelType.name}" }
            scope.after(select) {
                if (outcome !is Outcome.Returned) return@after
                observe("selected") {
                    val view = receiver ?: return@observe
                    val active = panel.get() ?: return@observe
                    if (!pager.declaringClass.isInstance(active) || pager.get(active) !== view) return@observe
                    val index = Members.callOrNull(view, "getCurrentItem") as? Int ?: return@observe
                    val adapter = Members.callOrNull(view, "getAdapter") ?: return@observe
                    val size = Members.callOrNull(adapter, "getCount") as? Int ?: return@observe
                    if (index !in 0 until size) return@observe
                    val id = videoId(Members.callOrNull(adapter, "getItem", index)) ?: return@observe
                    selected(index, size, id)
                }
            }
            trace("pager_ready")
        }
    }

    private fun findMethod(owner: Class<*>, name: String, vararg params: Class<*>): Method =
        generateSequence(owner) { it.superclass }.firstNotNullOfOrNull { type ->
            try {
                type.getDeclaredMethod(name, *params)
            } catch (_: NoSuchMethodException) {
                null
            }
        } ?: throw NoSuchMethodException("${owner.name}.$name")

    private fun home(receiver: Any?): Boolean {
        // Superclass load-more hooks can fire on sibling panels carrying eventType "homepage_hot"; ignore them so they
        // cannot hijack the active home panel reference or wipe its pagination history.
        if (receiver == null || !panelType.isInstance(receiver)) return false
        if (Members.callOrNull(receiver, "getEventType") != "homepage_hot") return false
        if (panel.get() === receiver) return true
        panel = WeakReference(receiver)
        batches.clear()
        pages.clear()
        recent.clear()
        selections = 0
        sinceBatch = 0
        lastBatchAt = 0L
        lastLoopAt = null
        return true
    }

    private fun videoId(item: Any?): String? {
        if (item == null) return null
        val raw = (Members.fieldOrNull(item, "aid") ?: Members.serializedOrNull(item, "aweme_id")) as? String
        return raw?.takeIf { it.isNotBlank() && it != "0" }
    }

    fun batch(receiver: Any?, refresh: Boolean, hasMore: Boolean?, input: List<*>, kept: List<*>) = observe("batch") {
        if (!home(receiver)) return@observe
        // Load-more can deliver the accumulated list; compare its tail rather than the repeated prefix.
        val ids = input.takeLast(WINDOW).map(::videoId)
        val retained = kept.takeLast(WINDOW).mapNotNull(::videoId).toSet()
        val known = ids.filterNotNull()
        val overlap = known.count { id -> batches.any { id in it.ids } }
        val fresh = retained.count { id -> batches.none { id in it.kept } }
        val same = if (known.isEmpty() || known.size != ids.size) 0 else batches.indexOfFirst { it.ids == ids } + 1
        // Compare against the previous kept count so in-place removals do not understate newly appended items.
        val delta = batches.firstOrNull()?.let { input.size - it.keptSize }
        if (batches.size == 3) batches.removeLast()
        batches.addFirst(Batch(kept.size, ids, retained))
        sequence++
        lastBatchAt = System.nanoTime()
        trace(
            "batch seq=$sequence source=${if (refresh) "refresh" else "more"} hasMore=$hasMore " +
                "in=${input.size} kept=${kept.size} delta=$delta overlap=$overlap/${known.size} " +
                "sameTailAgo=$same freshKept=$fresh/${retained.size} pages=$sinceBatch lastIndex=${pages.lastOrNull()?.index}",
        )
        sinceBatch = 0
    }

    private fun selected(index: Int, size: Int, id: String) {
        val page = Page(index, id)
        if (pages.lastOrNull() == page) return
        if (pages.size == MAX_PERIOD * 2) pages.removeFirst()
        pages.addLast(page)
        selections++
        sinceBatch++
        if (selections <= 2 || selections % 12 == 0) {
            trace("progress seq=$sequence selections=$selections index=$index size=$size sinceBatch=$sinceBatch")
        }
        val now = System.nanoTime()
        if (lastLoopAt?.let { now - it < LOOP_COOLDOWN_NS } == true) return
        val end = pages.size
        val period = (2..end / 2).firstOrNull { length ->
            (end - length until end).all { pages[it].id == pages[it - length].id }
        } ?: return
        lastLoopAt = now
        val positions = pages.takeLast(2 * period).joinToString(",") { it.index.toString() }
        val age = if (lastBatchAt == 0L) null else (now - lastBatchAt) / 1_000_000
        Log.i("feed.filter home_repeat seq=$sequence period=$period positions=$positions size=$size sinceBatch=$sinceBatch ageMs=$age")
        for (entry in recent) Log.i("feed.filter home_ctx $entry")
    }

    /** A missing optional observer must not disable filtering or interfere with a host callback. */
    @Synchronized
    private fun observe(stage: String, action: () -> Unit) {
        try {
            action()
        } catch (failure: Exception) {
            if (failures.add(stage)) Log.i("feed.filter home_unavailable stage=$stage type=${failure.javaClass.simpleName}")
        } catch (failure: LinkageError) {
            if (failures.add(stage)) Log.i("feed.filter home_unavailable stage=$stage type=${failure.javaClass.simpleName}")
        }
    }

    private fun trace(event: String) {
        if (recent.size == MAX_RECENT) recent.removeFirst()
        recent.addLast(event)
        // Keep a retry storm from flooding debug logcat before a repeat can be inspected.
        val now = System.nanoTime()
        if (now - windowStart >= REPORT_WINDOW_NS) {
            reports = 0
            windowStart = now
        }
        if (++reports <= MAX_REPORTS_PER_WINDOW) Log.d("feed.filter home_$event")
    }

    private companion object {
        const val WINDOW = 64
        const val MAX_PERIOD = 16
        const val MAX_RECENT = 8
        const val REPORT_WINDOW_NS = 10_000_000_000L
        const val LOOP_COOLDOWN_NS = 30_000_000_000L
        const val MAX_REPORTS_PER_WINDOW = 12
    }
}
