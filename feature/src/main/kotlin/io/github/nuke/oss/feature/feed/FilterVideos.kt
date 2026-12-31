package io.github.nuke.oss.feature.feed

import io.github.nuke.oss.feature.api.FeatureConfig
import io.github.nuke.oss.feature.api.FeatureEntry
import io.github.nuke.oss.feature.api.FeatureScope
import io.github.nuke.oss.feature.api.IntOption
import io.github.nuke.oss.feature.api.before
import io.github.nuke.oss.feature.api.enumSetOption
import io.github.nuke.oss.feature.api.intOption
import io.github.nuke.oss.feature.api.stringListOption
import io.github.nuke.oss.feature.common.VideoFacts
import io.github.nuke.oss.host.reflect.Members
import io.github.nuke.oss.query.defs.FeedQueries
import io.github.nuke.oss.runtime.annotation.Category
import io.github.nuke.oss.runtime.annotation.Feature
import io.github.nuke.oss.runtime.annotation.Optional
import io.github.nuke.oss.runtime.annotation.Requires
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Takes videos out of the home page before they are shown. Mutable home feed lists are filtered in place so the
 * presenter's backing model stays aligned with the panel adapter; on load-more the active video and its
 * already-watched prefix stay intact. One video always stays.
 */
@Feature(id = "feed.filter", category = Category.FEED, hotToggle = true)
@Requires(queries = [FeedQueries.ShowRefreshed::class, FeedQueries.ShowMore::class])
@Optional(
    queries = [
        FeedQueries.KindOfPost::class,
        FeedQueries.PageSelected::class,
    ],
)
object FilterVideos : FeatureEntry {
    enum class Kind { ADS, GENERATED, LIVE, PLAIN, IMAGES, LIVE_PHOTOS, MUSIC_PROMOTION, PANORAMA, XIGUA, STORY, ARTICLES, TEXT }

    val kinds = enumSetOption(Kind.ADS)

    // Zero is no limit.
    val minLikes = limit()
    val maxLikes = limit()
    val minComments = limit()
    val maxComments = limit()
    val minCollects = limit()
    val maxCollects = limit()
    val minShares = limit()
    val maxShares = limit()
    val minSeconds = limit()
    val maxSeconds = limit()
    val titleHas = stringListOption()
    val titleLacks = stringListOption()
    val olderThanDays = intOption(0, 0..36_500)
    val newerThanDays = intOption(0, 0..36_500)

    private fun limit(): IntOption = intOption(0, 0..2_000_000_000)

    private const val TEXT_KIND = "文字" // i18n-ignore: the host's own text
    private const val NOTE_KIND = "笔记" // i18n-ignore: the host's own text
    private const val SHRINK_MARK = "isDeleteWhenLoadMoreOnRecommendPage"
    private const val DAY_MS = 86_400_000L
    private val EMPTY_INDICES = IntArray(0)

    override fun FeatureScope.install() {
        val showRefreshed = queries.method(FeedQueries.ShowRefreshed)
        val showMore = queries.method(FeedQueries.ShowMore)
        val kindOf = if (isAvailable(FeedQueries.KindOfPost)) queries.method(FeedQueries.KindOfPost).apply { isAccessible = true } else null
        val owner = showRefreshed.declaringClass
        val pagerSelect = if (isAvailable(FeedQueries.PageSelected)) queries.method(FeedQueries.PageSelected).apply { isAccessible = true } else null
        val pagerField = pagerSelect?.let { resolvePagerField(owner, it.declaringClass) }
        val activeVideo = ActiveVideoLocator(pagerField)
        val trace = HomeFeedDiagnostics(owner)
        trace.install(this, pagerSelect, pagerField)

        fun hookReceiver(target: Method, refresh: Boolean) {
            before(target) {
                val items = args[0] as? List<*> ?: return@before
                val protectedThrough = if (refresh) -1 else activeVideo.positionIn(receiver, items)
                val removed = if (hasActiveRule(config)) {
                    excludedIndices(items, protectedThrough) { isUnwanted(it, config, kindOf) }
                } else {
                    EMPTY_INDICES
                }
                val original: List<*>
                val kept: List<*>
                if (removed.isEmpty()) {
                    original = items
                    kept = items
                } else {
                    // Snapshot before mutating so diagnostics compare the pre-filter input against the kept list.
                    original = ArrayList<Any?>(items)
                    val removedHead = if (!refresh && removed[0] == 0) original.firstOrNull() else null
                    kept = removeExcluded(items, original, removed) { args[0] = it }
                    if (removedHead != null) preserveShrinkMark(removedHead, kept)
                }
                val hasMore = if (args.size >= 2) args[1] as? Boolean else null
                trace.batch(receiver, refresh, hasMore, original, kept)
            }
        }

        hookReceiver(showRefreshed, refresh = true)
        if (showMore != showRefreshed) hookReceiver(showMore, refresh = false)
    }

    /** Indices of excluded videos after [protectedThrough], keeping at least one item in the list. */
    internal fun excludedIndices(items: List<*>, protectedThrough: Int = -1, unwanted: (Any) -> Boolean): IntArray {
        if (items.size <= 1) return EMPTY_INDICES
        val start = (protectedThrough + 1).coerceAtLeast(0)
        if (start >= items.size) return EMPTY_INDICES
        var remaining = items.size
        val removed = ArrayList<Int>()
        for (index in start until items.size) {
            if (remaining <= 1) break
            val item = items[index] ?: continue
            if (unwanted(item)) {
                removed.add(index)
                remaining--
            }
        }
        return if (removed.isEmpty()) EMPTY_INDICES else IntArray(removed.size) { removed[it] }
    }

    private fun removeExcluded(
        items: List<*>,
        original: List<Any?>,
        removed: IntArray,
        replaceArgument: (List<*>) -> Unit,
    ): List<*> {
        if (items is MutableList<*>) {
            try {
                for (i in removed.lastIndex downTo 0) items.removeAt(removed[i])
                return items
            } catch (_: UnsupportedOperationException) {
                // Fixed-size or unmodifiable lists fall back to a filtered copy handed to the panel in place.
            }
        }
        val copy = ArrayList<Any?>(original.size - removed.size)
        var skip = 0
        for (index in original.indices) {
            if (skip < removed.size && removed[skip] == index) {
                skip++
            } else {
                copy.add(original[index])
            }
        }
        replaceArgument(copy)
        return copy
    }

    /**
     * When the host trims old head items on load-more, it marks the new head so the panel suppresses spurious page
     * selection callbacks. Carry that mark to the new head if index 0 is removed.
     */
    private fun preserveShrinkMark(removedHead: Any, kept: List<*>) {
        val newHead = kept.firstOrNull { it != null } ?: return
        if (removedHead === newHead) return
        if (runCatching { Members.fieldOrNull(removedHead, SHRINK_MARK) as? Boolean }.getOrNull() != true) return
        runCatching {
            Members.set(newHead, SHRINK_MARK, true)
            Members.set(removedHead, SHRINK_MARK, false)
        }
    }

    private fun resolvePagerField(owner: Class<*>, pagerType: Class<*>): Field? = try {
        generateSequence(owner) { it.superclass }
            .flatMap { it.declaredFields.asSequence() }
            .filter { it.type == pagerType && !Modifier.isStatic(it.modifiers) }
            .singleOrNull()
            ?.apply { isAccessible = true }
    } catch (_: Exception) {
        null
    } catch (_: LinkageError) {
        null
    }

    private fun hasActiveRule(config: FeatureConfig): Boolean =
        config[kinds].isNotEmpty() ||
            config[minLikes] > 0 || config[maxLikes] > 0 ||
            config[minComments] > 0 || config[maxComments] > 0 ||
            config[minCollects] > 0 || config[maxCollects] > 0 ||
            config[minShares] > 0 || config[maxShares] > 0 ||
            config[minSeconds] > 0 || config[maxSeconds] > 0 ||
            config[titleHas].isNotEmpty() || config[titleLacks].isNotEmpty() ||
            config[olderThanDays] > 0 || config[newerThanDays] > 0

    private fun isUnwanted(video: Any, config: FeatureConfig, kindOf: Method?): Boolean {
        val facts = VideoFacts(video)
        return isOfKind(facts, config[kinds], video, kindOf) || isOutside(facts, config) || hasTitle(facts, config) || hasAge(facts, config)
    }

    private fun isOfKind(facts: VideoFacts, kinds: Set<Kind>, video: Any, kindOf: Method?): Boolean {
        // Posts with text on a picture count as pictures too, but not for the user.
        val name by lazy(LazyThreadSafetyMode.NONE) { kindOf?.let { nameOf(video, it) } }
        return kinds.any { kind ->
            when (kind) {
                Kind.ADS -> facts.isAd
                Kind.GENERATED -> facts.isGenerated
                Kind.LIVE -> facts.type == 101
                Kind.PLAIN -> facts.type == 0 || facts.type == 4
                Kind.IMAGES -> (facts.type == 2 || facts.type == 68) && !facts.isLivePhoto && name != TEXT_KIND && name != NOTE_KIND
                Kind.LIVE_PHOTOS -> facts.isLivePhoto && name != TEXT_KIND && name != NOTE_KIND
                Kind.MUSIC_PROMOTION -> facts.type == 117 || facts.type == 155
                Kind.PANORAMA -> facts.isPanorama
                Kind.XIGUA -> facts.isFromXigua
                Kind.STORY -> facts.isStory
                Kind.ARTICLES -> facts.isArticle
                Kind.TEXT -> name == TEXT_KIND
            }
        }
    }

    private fun nameOf(video: Any, kindOf: Method): String? = try {
        kindOf.invoke(null, video) as? String
    } catch (_: ReflectiveOperationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    /** What has no numbers, such as a live stream, has no limits either. */
    private fun isOutside(facts: VideoFacts, config: FeatureConfig): Boolean {
        val likes = facts.likes ?: return false
        val comments = facts.comments ?: return false
        val collects = facts.collects ?: return false
        val shares = facts.shares ?: return false
        val seconds = facts.durationMs?.div(1000) ?: return false
        fun wrong(value: Long, min: IntOption, max: IntOption) = config[min].let { it > 0 && value < it } || config[max].let { it > 0 && value > it }
        return wrong(likes, minLikes, maxLikes) || wrong(comments, minComments, maxComments) || wrong(collects, minCollects, maxCollects) ||
            wrong(shares, minShares, maxShares) || wrong(seconds, minSeconds, maxSeconds)
    }

    private fun hasTitle(facts: VideoFacts, config: FeatureConfig): Boolean {
        val title = facts.text.replace("\n", "")
        return config[titleHas].any { it in title } || config[titleLacks].any { it !in title }
    }

    private fun hasAge(facts: VideoFacts, config: FeatureConfig): Boolean {
        val age = System.currentTimeMillis() - (facts.createdAt ?: return false) * 1000
        return config[olderThanDays].let { it > 0 && age > it * DAY_MS } || config[newerThanDays].let { it > 0 && age < it * DAY_MS }
    }
}

/**
 * Finds the video currently displayed by the feed panel and its index in an incoming batch, matching instance identity,
 * aid/aweme_id, then storyWrappedAwemeId in either direction. Checks the pager's current index first in each pass so
 * duplicate IDs do not snap to an earlier entry.
 */
private class ActiveVideoLocator(private val pagerField: Field?) {
    private data class ActiveVideo(val item: Any, val pagerIndex: Int = -1)

    fun positionIn(panel: Any?, items: List<*>): Int {
        if (panel == null || items.isEmpty()) return -1
        val active = currentOf(panel) ?: return -1
        val current = active.item
        val preferred = active.pagerIndex
        findIndex(items, preferred) { it === current }?.let { return it }
        val id = videoId(current)
        if (id != null) {
            findIndex(items, preferred) { candidate -> candidate != null && videoId(candidate) == id }?.let { return it }
        }
        val wrapped = wrappedId(current)
        if (wrapped != null || id != null) {
            findIndex(items, preferred) { candidate ->
                if (candidate == null) return@findIndex false
                val candidateWrapped = wrappedId(candidate)
                (wrapped != null && videoId(candidate) == wrapped) ||
                    (id != null && candidateWrapped == id) ||
                    (wrapped != null && candidateWrapped == wrapped)
            }?.let { return it }
        }
        return -1
    }

    private inline fun findIndex(items: List<*>, preferred: Int, predicate: (Any?) -> Boolean): Int? {
        if (preferred in items.indices && predicate(items[preferred])) return preferred
        for (index in items.indices) {
            if (index != preferred && predicate(items[index])) return index
        }
        return null
    }

    private fun currentOf(panel: Any): ActiveVideo? {
        val fromPager = pagerField?.takeIf { it.declaringClass.isInstance(panel) }?.let { field ->
            runCatching {
                val pager = field.get(panel) ?: return@runCatching null
                val index = Members.callOrNull(pager, "getCurrentItem") as? Int ?: return@runCatching null
                val adapter = Members.callOrNull(pager, "getAdapter") ?: return@runCatching null
                val count = Members.callOrNull(adapter, "getCount") as? Int ?: return@runCatching null
                if (index in 0 until count) Members.callOrNull(adapter, "getItem", index)?.let { ActiveVideo(it, index) } else null
            }.getOrNull()
        }
        if (fromPager != null) return fromPager
        val fallback = runCatching { Members.callOrNull(panel, "getCurrentAweme") }.getOrNull() ?: return null
        return ActiveVideo(fallback)
    }

    private fun videoId(item: Any): String? = readId(item) {
        Members.fieldOrNull(it, "aid") ?: Members.serializedOrNull(it, "aweme_id")
    }

    private fun wrappedId(item: Any): String? = readId(item) {
        Members.fieldOrNull(it, "storyWrappedAwemeId")
    }

    private inline fun readId(owner: Any, read: (Any) -> Any?): String? =
        (runCatching { read(owner) }.getOrNull() as? String)?.takeIf { it.isNotBlank() && it != "0" }
}
