package io.github.nuke.oss.feature.feed

import io.github.nuke.oss.feature.FakeScope
import io.github.nuke.oss.feature.api.Option
import io.github.nuke.oss.feature.feed.FilterVideos.Kind
import io.github.nuke.oss.query.defs.FeedQueries
import io.github.nuke.oss.runtime.log.Log
import io.github.nuke.oss.runtime.log.LogLevel
import io.github.nuke.oss.runtime.log.LogSink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

@Suppress("unused", "UNUSED_PARAMETER", "PropertyName")
class FilterVideosTest {
    private class Pager {
        val adapter = Adapter()
        var currentItem = 0
        fun select(index: Int, smooth: Boolean = false, always: Boolean = false, speed: Int = 0) {
            currentItem = index
        }
    }

    private class Adapter {
        var videos = emptyList<Any?>()
        fun getItem(index: Int): Any? = videos[index]
        fun getCount(): Int = videos.size
    }

    private open class PanelBase {
        val pager = Pager()
        fun showLoadMoreLoading() = Unit
        fun showLoadMoreError(error: Exception) = Unit
    }

    private class Host(val eventType: String = "homepage_hot") : PanelBase() {
        var fallbackCurrent: Any? = null
        fun getCurrentAweme(): Any? = fallbackCurrent
        fun refreshed(videos: List<*>?) = Unit
        fun more(videos: List<*>?, hasMore: Boolean) = Unit
        fun moreWithExtra(videos: List<*>?, hasMore: Boolean, extra: Int) = Unit
    }

    private class SiblingPanel(val eventType: String = "homepage_hot") : PanelBase()

    private class MinimalHost {
        fun refreshed(videos: List<*>?) = Unit
        fun more(videos: List<*>?, hasMore: Boolean) = Unit
    }

    private object Kinds { @JvmStatic private fun name(video: Any?): String = (video as Video).kind ?: error("half loaded") }

    private class Author(@JvmField val is_ad_fake: Boolean = false)
    private class Counts(@JvmField val digg_count: Long, @JvmField val comment_count: Long = 5, @JvmField val collect_count: Long = 5, @JvmField val share_count: Long = 5)
    private class File(@JvmField val duration: Int = 9_000, @JvmField val format: String = "")
    private class Risk(@JvmField val content: String)
    private open class Video(
        val name: String,
        @JvmField val aweme_type: Int = 0,
        @JvmField val desc: String? = null,
        @JvmField val create_time: Long = 0,
        private val counts: Counts? = null,
        private val file: File? = null,
        @JvmField val author: Author? = Author(),
        val kind: String? = null,
        @JvmField val is_live_photo: Int = 0,
        @JvmField val risk_infos: Risk? = null,
        @JvmField val story_interactive_label: String? = null,
        @JvmField val article_info: Any? = null,
        @JvmField val external_video_type: Int = 0,
        @JvmField val aweme_id: String = name,
        @JvmField val is_ads: Boolean = false,
        @JvmField val storyWrappedAwemeId: String? = null,
        @JvmField var isDeleteWhenLoadMoreOnRecommendPage: Boolean = false,
    ) {
        fun getStatistics() = counts
        fun getVideo() = file
        open fun getAwemeRawAd(): Any? = null
    }

    private val refreshed = Host::class.java.getDeclaredMethod("refreshed", List::class.java)
    private val more = Host::class.java.declaredMethods.single { it.name == "more" }
    private val name = Kinds::class.java.declaredMethods.single { it.name == "name" }
    private val select = Pager::class.java.declaredMethods.single { it.name == "select" && it.parameterCount == 4 }
    private val scope = FakeScope(
        mapOf(
            FeedQueries.ShowRefreshed to refreshed,
            FeedQueries.ShowMore to more,
            FeedQueries.KindOfPost to name,
            FeedQueries.PageSelected to select,
        ),
    ).install(FilterVideos)
    private val plain = Video("plain")

    private data class LogEntry(val level: LogLevel, val message: String)

    private fun captureLogs(block: (MutableList<LogEntry>) -> Unit) {
        val captured = ArrayList<LogEntry>()
        val previous = Log.sink
        Log.sink = LogSink { level, message, _ -> captured += LogEntry(level, message) }
        try {
            block(captured)
        } finally {
            Log.sink = previous
        }
    }

    /** The names of what is left next to a video that no rule but one of those for plain videos can match. */
    private fun left(vararg videos: Video): List<String> {
        var shown: List<*>? = null
        scope.call(more, Collections.unmodifiableList(listOf(*videos, Video("last", 77))), false) { shown = it[0] as List<*>; null }
        return shown!!.map { (it as Video).name } - "last"
    }

    private fun <T : Any> only(vararg options: Pair<Option<T>, T>) {
        scope.values.clear()
        scope.values[FilterVideos.kinds] = emptySet<Kind>()
        for ((option, value) in options) scope.values[option] = value
    }

    @Test fun adsGoByDefault() {
        val raw = object : Video("raw") { override fun getAwemeRawAd(): Any = 1 }
        val broken = object : Video("broken") { override fun getAwemeRawAd(): Any? = error("half loaded") }
        assertEquals(listOf("plain", "broken"), left(plain, raw, broken, Video("no author", author = null), Video("fake", author = Author(true)), Video("type", 9001)))
    }

    @Test fun everyKind() {
        val videos = arrayOf(
            Video("generated", 1, risk_infos = Risk("作品含 AI 生成内容")), Video("live", 101), plain, Video("images", 2, kind = "图文"), Video("note", 68, kind = "笔记"),
            Video("moving", 2, is_live_photo = 1, kind = "图文"), Video("music", 117), Video("round", 135, file = File(format = "vr")), Video("xigua", 1, external_video_type = 1),
            Video("daily", 1, story_interactive_label = "日常"), Video("article", 1, article_info = 1), Video("text", 2, kind = "文字"), Video("unknown", 2),
        )
        val gone = mapOf(
            Kind.ADS to emptyList(), Kind.GENERATED to listOf("generated"), Kind.LIVE to listOf("live"), Kind.PLAIN to listOf("plain"), Kind.IMAGES to listOf("images", "unknown"),
            Kind.LIVE_PHOTOS to listOf("moving"), Kind.MUSIC_PROMOTION to listOf("music"), Kind.PANORAMA to listOf("round"), Kind.XIGUA to listOf("xigua"),
            Kind.STORY to listOf("daily"), Kind.ARTICLES to listOf("article"), Kind.TEXT to listOf("text"),
        )
        for (kind in Kind.entries) {
            only(FilterVideos.kinds to setOf(kind))
            assertEquals("$kind", gone.getValue(kind), videos.map { it.name } - left(*videos).toSet())
        }
    }

    @Test fun numbers() {
        fun video(likes: Long) = Video("$likes", counts = Counts(likes), file = File())
        val videos = arrayOf(video(1), video(10), video(100), Video("no numbers"))
        only(FilterVideos.minLikes to 10, FilterVideos.maxLikes to 99)
        assertEquals(listOf("10", "no numbers"), left(*videos))
        only(FilterVideos.minSeconds to 9)
        assertEquals(4, left(*videos).size)
        only(FilterVideos.minSeconds to 10)
        assertEquals(listOf("no numbers"), left(*videos))
        for (option in listOf(FilterVideos.maxComments, FilterVideos.maxCollects, FilterVideos.maxShares)) {
            only(option to 4)
            assertEquals(listOf("no numbers"), left(*videos))
        }
    }

    @Test fun titles() {
        val videos = arrayOf(Video("a", desc = "one\ntwo"), Video("b", desc = "two"), Video("c"))
        only(FilterVideos.titleHas to listOf("onetwo", "x"))
        assertEquals(listOf("b", "c"), left(*videos))
        only(FilterVideos.titleLacks to listOf("two"))
        assertEquals(listOf("a", "b"), left(*videos))
    }

    @Test fun ages() {
        fun video(days: Int) = Video("$days", create_time = System.currentTimeMillis() / 1000 - days * 86_400L - 60)
        val videos = arrayOf(video(1), video(10), Video("unknown"))
        only(FilterVideos.olderThanDays to 5)
        assertEquals(listOf("1", "unknown"), left(*videos))
        only(FilterVideos.newerThanDays to 5)
        assertEquals(listOf("10", "unknown"), left(*videos))
    }

    @Test fun oneVideoStays() {
        only(FilterVideos.kinds to setOf(Kind.PLAIN))
        var shown: Any? = null
        val videos = listOf(plain, Video("other"))
        scope.call(refreshed, videos) { shown = it[0]; null }
        assertEquals(listOf(videos[1]), shown)
        val kept = listOf(Video("live", 101))
        scope.call(refreshed, kept) { shown = it[0]; null }
        assertSame("the host's own list when nothing goes", kept, shown)
        scope.call(refreshed, null) { shown = it[0]; null }
        assertEquals(null, shown)
    }

    @Test fun mutableModelListsAreFilteredInPlaceWhileUnmodifiableFallBackToCopy() {
        val panel = Host()
        val v0 = Video("v0")
        val ad1 = Video("ad1", is_ads = true)
        val v2 = Video("v2")
        val model = mutableListOf<Any?>(v0, ad1, v2)

        var receivedRef: Any? = null
        scope.call(refreshed, model, receiver = panel) { receivedRef = it[0]; null }
        assertSame(model, receivedRef)
        assertEquals(listOf(v0, v2), model)

        panel.pager.adapter.videos = model.toList()
        panel.pager.select(1)
        val ad3 = Video("ad3", is_ads = true)
        val v4 = Video("v4")
        val ad5 = Video("ad5", aweme_type = 9001)
        val v6 = Video("v6")
        model.addAll(listOf(ad3, v4, ad5, v6))

        scope.call(more, model, true, receiver = panel) { receivedRef = it[0]; null }
        assertSame(model, receivedRef)
        assertEquals(listOf(v0, v2, v4, v6), model)

        val unmodifiable = Collections.unmodifiableList(arrayListOf<Any?>(ad1, v2))
        scope.call(refreshed, unmodifiable, receiver = panel) { receivedRef = it[0]; null }
        assertNotSame(unmodifiable, receivedRef)
        assertEquals(listOf(v2), receivedRef)
        assertEquals(2, unmodifiable.size)
    }

    @Test fun loadMoreProtectsActivePrefixWhileRefreshFiltersAll() {
        val panel = Host()
        val ad0 = Video("ad0", is_ads = true)
        val model = mutableListOf<Any?>(ad0)
        scope.call(refreshed, model, receiver = panel)
        assertEquals(listOf(ad0), model)
        panel.pager.adapter.videos = model.toList()
        panel.pager.select(0)

        val ad1 = Video("ad1", is_ads = true)
        val v2 = Video("v2", create_time = System.currentTimeMillis() / 1000 - 8 * 86_400L)
        val ad3 = Video("ad3", is_ads = true)
        val v4 = Video("v4", create_time = System.currentTimeMillis() / 1000 - 1 * 86_400L)
        model.addAll(listOf(ad1, v2, ad3, v4))
        scope.call(more, model, true, receiver = panel)
        assertEquals(listOf(ad0, v2, v4), model)

        // Advance to v2 and tighten olderThanDays so v2 would match; 0..1 must stay protected on load-more.
        panel.pager.adapter.videos = model.toList()
        panel.pager.select(1)
        scope.values[FilterVideos.olderThanDays] = 5
        val ad5 = Video("ad5", is_ads = true)
        val v6 = Video("v6", create_time = System.currentTimeMillis() / 1000 - 1 * 86_400L)
        model.addAll(listOf(ad5, v6))
        scope.call(more, model, true, receiver = panel)
        assertEquals(listOf(ad0, v2, v4, v6), model)

        // Refresh ignores the stale pager position and filters the whole batch.
        val fresh = mutableListOf<Any?>(ad0, v6)
        scope.call(refreshed, fresh, receiver = panel)
        assertEquals(listOf(v6), fresh)
    }

    @Test fun loadMoreMatchesActiveVideoByIdStoryWrapperAndPreferredPagerIndex() {
        val panel = Host()
        val prevAd = Video("prev-ad", is_ads = true)
        val nextAd = Video("next-ad", is_ads = true)
        val keep = Video("keep")

        // Distinct Aweme clone matched by aid/aweme_id.
        panel.pager.adapter.videos = listOf(Video("cur", is_ads = true))
        panel.pager.select(0)
        val curClone = Video("cur", is_ads = true)
        val byId = mutableListOf<Any?>(prevAd, curClone, nextAd, keep)
        scope.call(more, byId, true, receiver = panel)
        assertEquals(listOf(prevAd, curClone, keep), byId)

        // Forward storyWrappedAwemeId: active is wrapper, incoming batch has inner.
        panel.pager.adapter.videos = listOf(Video("wrapper", storyWrappedAwemeId = "inner"))
        panel.pager.select(0)
        val inner = Video("inner", is_ads = true)
        val forward = mutableListOf<Any?>(prevAd, inner, nextAd, keep)
        scope.call(more, forward, true, receiver = panel)
        assertEquals(listOf(prevAd, inner, keep), forward)

        // Reverse storyWrappedAwemeId: active is inner, incoming batch has wrapper.
        panel.pager.adapter.videos = listOf(Video("inner", is_ads = true))
        panel.pager.select(0)
        val wrapperInBatch = Video("wrapper", storyWrappedAwemeId = "inner", is_ads = true)
        val reverse = mutableListOf<Any?>(prevAd, wrapperInBatch, nextAd, keep)
        scope.call(more, reverse, true, receiver = panel)
        assertEquals(listOf(prevAd, wrapperInBatch, keep), reverse)

        // Shared storyWrappedAwemeId across distinct wrapper instances.
        panel.pager.adapter.videos = listOf(Video("wrapper-a", storyWrappedAwemeId = "inner"))
        panel.pager.select(0)
        val wrapperB = Video("wrapper-b", storyWrappedAwemeId = "inner", is_ads = true)
        val shared = mutableListOf<Any?>(prevAd, wrapperB, nextAd, keep)
        scope.call(more, shared, true, receiver = panel)
        assertEquals(listOf(prevAd, wrapperB, keep), shared)

        // Duplicate IDs: prefer pager.currentItem index over an earlier duplicate.
        val earlyDup = Video("dup", is_ads = true)
        val midAd = Video("mid-ad", is_ads = true)
        val currentDup = Video("dup", is_ads = true)
        panel.pager.adapter.videos = listOf(earlyDup, midAd, Video("dup", is_ads = true))
        panel.pager.select(2)
        val duplicated = mutableListOf<Any?>(earlyDup, midAd, currentDup, nextAd, keep)
        scope.call(more, duplicated, true, receiver = panel)
        assertEquals(listOf(earlyDup, midAd, currentDup, keep), duplicated)
    }

    @Test fun loadMoreFallsBackToGetCurrentAwemeWhenPagerQueryUnavailable() {
        val withoutPager = FakeScope(
            mapOf(
                FeedQueries.ShowRefreshed to refreshed,
                FeedQueries.ShowMore to more,
            ),
        ).install(FilterVideos)
        val panel = Host()
        val prevAd = Video("prev-ad", is_ads = true)
        val current = Video("current", is_ads = true)
        val nextAd = Video("next-ad", is_ads = true)
        val keep = Video("keep")
        panel.fallbackCurrent = current

        val items = mutableListOf<Any?>(prevAd, current, nextAd, keep)
        withoutPager.call(more, items, true, receiver = panel)
        assertEquals(listOf(prevAd, current, keep), items)
    }

    @Test fun loadMorePreservesShrinkMarkAndOperatesByIndexOnDuplicates() {
        val panel = Host()
        val tailAd = Video("tail-ad", is_ads = true)
        val v3 = Video("v3")

        // Head protected by active video keeps its shrink mark.
        val protectedHead = Video("head-ad", is_ads = true, isDeleteWhenLoadMoreOnRecommendPage = true)
        val v1 = Video("v1")
        val v2 = Video("v2")
        panel.pager.adapter.videos = listOf(v1, v2)
        panel.pager.select(1)
        val shrunkProtected = mutableListOf<Any?>(protectedHead, v1, v2, tailAd, v3)
        scope.call(more, shrunkProtected, true, receiver = panel)
        assertEquals(listOf(protectedHead, v1, v2, v3), shrunkProtected)
        assertTrue(protectedHead.isDeleteWhenLoadMoreOnRecommendPage)

        // Head removed on mutable list transfers mark to new head.
        panel.pager.adapter.videos = emptyList()
        val removedHead = Video("removed-head", is_ads = true, isDeleteWhenLoadMoreOnRecommendPage = true)
        val nextHead = Video("next-head")
        val shrunkMutable = mutableListOf<Any?>(removedHead, nextHead, tailAd, v3)
        scope.call(more, shrunkMutable, true, receiver = panel)
        assertEquals(listOf(nextHead, v3), shrunkMutable)
        assertFalse(removedHead.isDeleteWhenLoadMoreOnRecommendPage)
        assertTrue(nextHead.isDeleteWhenLoadMoreOnRecommendPage)

        // Leading null in kept list skips to first non-null element.
        val removedWithNull = Video("removed-null-head", is_ads = true, isDeleteWhenLoadMoreOnRecommendPage = true)
        val firstNonNull = Video("first-non-null")
        val withNull = mutableListOf<Any?>(removedWithNull, null, firstNonNull, tailAd)
        scope.call(more, withNull, true, receiver = panel)
        assertEquals(listOf(null, firstNonNull), withNull)
        assertFalse(removedWithNull.isDeleteWhenLoadMoreOnRecommendPage)
        assertTrue(firstNonNull.isDeleteWhenLoadMoreOnRecommendPage)

        // Index-based exclusion handles duplicate references without removing the protected copy.
        val dupAd = Video("dup-ad", is_ads = true)
        val indices = FilterVideos.excludedIndices(listOf(dupAd, v1, dupAd), protectedThrough = 0) { (it as Video).is_ads }
        assertEquals(listOf(2), indices.toList())
    }

    @Test fun homeDiagnosticsTracePaginationAndLoopsAnonymously() {
        captureLogs { logs ->
            val diagScope = FakeScope(
                mapOf(
                    FeedQueries.ShowRefreshed to refreshed,
                    FeedQueries.ShowMore to more,
                    FeedQueries.PageSelected to select,
                ),
            ).install(FilterVideos)
            assertTrue(logs.any { it.level == LogLevel.DEBUG && "home_pager_ready" in it.message })

            val panel = Host()
            val other = Host("homepage_follow")
            val sibling = SiblingPanel()
            val model = mutableListOf<Any?>(Video("private-one"), Video("private-ad-0", is_ads = true), Video("private-two"))
            diagScope.call(refreshed, model, receiver = panel)
            // Inherited load-more hooks on PanelBase are resolved via superclass traversal.
            diagScope.call(PanelBase::class.java.getDeclaredMethod("showLoadMoreLoading"), receiver = panel)
            // Sibling PanelBase subclasses with eventType="homepage_hot" must not hijack panel or clear history.
            diagScope.call(PanelBase::class.java.getDeclaredMethod("showLoadMoreLoading"), receiver = sibling)
            diagScope.call(PanelBase::class.java.getDeclaredMethod("showLoadMoreError", Exception::class.java), IllegalArgumentException("sibling-error"), receiver = sibling)
            model.addAll(listOf(Video("private-ad", is_ads = true), Video("private-three")))
            diagScope.call(more, model, true, receiver = panel)
            // Retry with no new videos added to the mutated list reports delta=0; second repeat flags sameTailAgo=1.
            diagScope.call(more, model, false, receiver = panel)
            diagScope.call(more, model, false, receiver = panel)
            diagScope.call(PanelBase::class.java.getDeclaredMethod("showLoadMoreError", Exception::class.java), IllegalStateException("private-error"), receiver = panel)

            assertTrue(logs.any { it.level == LogLevel.DEBUG && "home_loading seq=1" in it.message })
            assertEquals(1, logs.count { "home_loading" in it.message })
            assertTrue(logs.none { "IllegalArgumentException" in it.message })
            assertTrue(logs.any { it.level == LogLevel.DEBUG && "source=refresh hasMore=null in=3 kept=2 delta=null" in it.message })
            assertTrue(logs.any { it.level == LogLevel.DEBUG && "source=more hasMore=true in=4 kept=3 delta=2 overlap=2/4 sameTailAgo=0 freshKept=1/3" in it.message })
            assertTrue(logs.any { it.level == LogLevel.DEBUG && "hasMore=false in=3 kept=3 delta=0 overlap=3/3 sameTailAgo=0 freshKept=0/3" in it.message })
            assertTrue(logs.any { it.level == LogLevel.DEBUG && "hasMore=false in=3 kept=3 delta=0 overlap=3/3 sameTailAgo=1 freshKept=0/3" in it.message })
            assertTrue(logs.any { it.level == LogLevel.DEBUG && "home_error seq=4 type=IllegalStateException" in it.message })
            // Routine tracing stays out of INFO so it does not crowd the 500-line diagnostics buffer.
            assertTrue(logs.none { it.level >= LogLevel.INFO && "home_" in it.message })

            val videos = List(3) { Video("private-$it") }
            for (target in listOf(panel, other)) {
                target.pager.adapter.videos = videos
                diagScope.call(refreshed, ArrayList(videos), receiver = target)
            }
            repeat(6) {
                other.pager.select(it % 3)
                diagScope.call(select, it % 3, false, false, 0, receiver = other.pager)
            }
            assertTrue(logs.none { "home_repeat" in it.message })

            // Sibling load-more mid-session must not disrupt home page-loop detection either.
            diagScope.call(PanelBase::class.java.getDeclaredMethod("showLoadMoreLoading"), receiver = sibling)
            repeat(6) {
                panel.pager.select(it % 3)
                diagScope.call(select, it % 3, false, false, 0, receiver = panel.pager)
            }
            assertEquals(1, logs.count { it.level == LogLevel.INFO && "home_repeat" in it.message })
            assertTrue(logs.any { it.level == LogLevel.INFO && "period=3 positions=0,1,2,0,1,2 size=3 sinceBatch=6" in it.message })
            assertTrue(logs.any { it.level == LogLevel.INFO && "home_ctx batch " in it.message })
            assertTrue(logs.none { "private" in it.message })
        }
    }

    @Test fun homeDiagnosticsReadsHasMoreFromOverloadsWithExtraParameters() {
        captureLogs { logs ->
            val moreExtra = Host::class.java.declaredMethods.single { it.name == "moreWithExtra" }
            val diagScope = FakeScope(
                mapOf(
                    FeedQueries.ShowRefreshed to refreshed,
                    FeedQueries.ShowMore to moreExtra,
                    FeedQueries.PageSelected to select,
                ),
            ).install(FilterVideos)

            val panel = Host()
            val model = mutableListOf<Any?>(Video("v1"), Video("v2"))
            diagScope.call(moreExtra, model, true, 42, receiver = panel)
            assertTrue(logs.any { it.level == LogLevel.DEBUG && "source=more hasMore=true in=2 kept=2" in it.message })
        }
    }

    @Test fun missingDiagnosticsHooksDegradeGracefullyWithoutBreakingFiltering() {
        captureLogs { logs ->
            val minRefreshed = MinimalHost::class.java.getDeclaredMethod("refreshed", List::class.java)
            val minMore = MinimalHost::class.java.declaredMethods.single { it.name == "more" }
            val minScope = FakeScope(
                mapOf(
                    FeedQueries.ShowRefreshed to minRefreshed,
                    FeedQueries.ShowMore to minMore,
                ),
            ).install(FilterVideos)

            assertTrue(logs.any { it.level == LogLevel.INFO && "home_unavailable stage=loading" in it.message })
            assertTrue(logs.any { it.level == LogLevel.INFO && "home_unavailable stage=error" in it.message })
            assertTrue(logs.any { it.level == LogLevel.INFO && "home_unavailable stage=pager" in it.message })

            val model = mutableListOf<Any?>(Video("ad", is_ads = true), Video("keep"))
            minScope.call(minRefreshed, model, receiver = MinimalHost())
            assertEquals(listOf("keep"), model.map { (it as Video).name })
        }
    }
}
