package io.github.tancan1998.xviewtv.core.domain

import io.github.tancan1998.xviewtv.core.model.*
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class VideoFilterTest {
    private fun post(id: String, media: List<MediaAttachment>, like: Long? = null, repost: String? = null) = Post(
        id, ProviderId("x-web"), Author("u", "user", "User"), "", Instant.EPOCH, media,
        "https://x.com/user/status/$id", repostedPostId = repost, likeCount = like,
    )

    private fun video(id: String, duration: Long? = null, w: Int? = 1920, h: Int? = 1080) =
        Video(id, emptyList(), durationMs = duration, width = w, height = h)

    private val posts = listOf(
        post("short", listOf(video("v1", 10_000L))),
        post("medium", listOf(video("v2", 90_000L, 1080, 1920))),
        post("long", listOf(video("v3", 400_000L))),
        post("verylong", listOf(video("v4", 900_000L))),
        post("gif", listOf(AnimatedGif("g1", emptyList(), width = 480, height = 480))),
        post("unknown", listOf(video("v5", null))),
    )

    @Test fun durationBucketsPartitionRealVideos() {
        val f = FilterAndSortVideos()
        assertEquals(listOf("short"), f(posts, VideoFilterCriteria(duration = DurationFilter.SHORT)).map { it.id })
        assertEquals(listOf("medium"), f(posts, VideoFilterCriteria(duration = DurationFilter.MEDIUM)).map { it.id })
        assertEquals(listOf("long"), f(posts, VideoFilterCriteria(duration = DurationFilter.LONG)).map { it.id })
        assertEquals(listOf("verylong"), f(posts, VideoFilterCriteria(duration = DurationFilter.VERY_LONG)).map { it.id })
    }

    @Test fun unknownDurationAndGifsNeverMatchNarrowDurationFilters() {
        assertFalse(VideoFilterRules.matchesDuration(posts.single { it.id == "gif" }, DurationFilter.SHORT))
        assertFalse(VideoFilterRules.matchesDuration(posts.single { it.id == "unknown" }, DurationFilter.LONG))
        assertTrue(VideoFilterRules.matchesDuration(posts.single { it.id == "unknown" }, DurationFilter.ALL))
    }

    @Test fun orientationUsesPrimaryVideoDimensions() {
        val f = FilterAndSortVideos()
        assertEquals(listOf("medium"), f(posts, VideoFilterCriteria(orientation = OrientationFilter.PORTRAIT)).map { it.id })
        assertTrue(f(posts, VideoFilterCriteria(orientation = OrientationFilter.LANDSCAPE)).map { it.id }.contains("short"))
        assertFalse(f(posts, VideoFilterCriteria(orientation = OrientationFilter.LANDSCAPE)).map { it.id }.contains("gif"))
    }

    @Test fun gifAndRepostTogglesExcludeMatchingPosts() {
        val f = FilterAndSortVideos()
        assertFalse(f(posts, VideoFilterCriteria(includeGifs = false)).map { it.id }.contains("gif"))
        val reposted = listOf(post("rt", listOf(video("v", 1000L)), repost = "orig"), post("own", listOf(video("v2", 1000L))))
        assertEquals(listOf("own"), f(reposted, VideoFilterCriteria(excludeReposts = true)).map { it.id })
    }

    @Test fun sortsAreStableAndPlaceMissingValuesLast() {
        val f = FilterAndSortVideos()
        assertEquals(listOf("verylong", "long", "medium", "short", "gif", "unknown"),
            f(posts, VideoFilterCriteria(sort = VideoSortOrder.DURATION_DESC)).map { it.id })
        assertEquals(listOf("short", "medium", "long", "verylong"), f(posts, VideoFilterCriteria(sort = VideoSortOrder.DURATION_ASC)).map { it.id }.take(4))
        assertEquals(listOf("gif", "unknown"), f(posts, VideoFilterCriteria(sort = VideoSortOrder.DURATION_ASC)).map { it.id }.drop(4))
    }

    @Test fun likesSortFallsBackToTimelineOrderWithoutCounts() {
        val f = FilterAndSortVideos()
        assertEquals(posts.map { it.id }, f(posts, VideoFilterCriteria(sort = VideoSortOrder.LIKES_DESC)).map { it.id })
        val liked = listOf(post("a", listOf(video("1")), like = 5), post("b", listOf(video("2")), like = 9),
            post("c", listOf(video("3")), like = 5), post("d", listOf(video("4")), like = null))
        assertEquals(listOf("b", "a", "c", "d"), f(liked, VideoFilterCriteria(sort = VideoSortOrder.LIKES_DESC)).map { it.id })
    }

    @Test fun codecRoundTripsEveryFieldAndRejectsMalformedValues() {
        val criteria = VideoFilterCriteria(DurationFilter.LONG, OrientationFilter.PORTRAIT,
            includeGifs = false, excludeReposts = true, sort = VideoSortOrder.LIKES_DESC)
        assertEquals(criteria, VideoFilterCodec.decode(VideoFilterCodec.encode(criteria)))
        assertEquals(VideoFilterCriteria(), VideoFilterCodec.decode(VideoFilterCodec.encode(VideoFilterCriteria())))
        assertNull(VideoFilterCodec.decode(null))
        assertNull(VideoFilterCodec.decode(""))
        assertNull(VideoFilterCodec.decode("ALL|ALL|true|false"))
        assertNull(VideoFilterCodec.decode("BOGUS|ALL|true|false|DEFAULT"))
        assertNull(VideoFilterCodec.decode("ALL|ALL|maybe|false|DEFAULT"))
        assertNull(VideoFilterCodec.decode("ALL|ALL|true|false|BOGUS"))
    }

    @Test fun defaultCriteriaIsTimelineOrderAndChipsCycleBackToStart() {
        val defaults = VideoFilterCriteria()
        assertTrue(defaults.isDefault)
        assertEquals(posts, FilterAndSortVideos()(posts, defaults))
        assertEquals(DurationFilter.ALL, defaults.nextDuration().nextDuration().nextDuration().nextDuration().nextDuration().duration)
        assertEquals(OrientationFilter.ALL, defaults.nextOrientation().nextOrientation().nextOrientation().orientation)
        assertEquals(VideoSortOrder.DEFAULT, defaults.nextSort().nextSort().nextSort().nextSort().sort)
    }
}
