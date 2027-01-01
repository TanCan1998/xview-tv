package io.github.tancan1998.xviewtv.core.domain

import io.github.tancan1998.xviewtv.core.model.AnimatedGif
import io.github.tancan1998.xviewtv.core.model.MediaAttachment
import io.github.tancan1998.xviewtv.core.model.Post
import io.github.tancan1998.xviewtv.core.model.Video

/** Duration buckets are a partition: SHORT < 30s, MEDIUM 30s–3min, LONG 3–10min, VERY_LONG > 10min. */
enum class DurationFilter { ALL, SHORT, MEDIUM, LONG, VERY_LONG }

enum class OrientationFilter { ALL, LANDSCAPE, PORTRAIT }

enum class VideoSortOrder { DEFAULT, DURATION_DESC, DURATION_ASC, LIKES_DESC }

/** Immutable filter state shared by the chip bar, the visible grid and the playback queue. */
data class VideoFilterCriteria(
    val duration: DurationFilter = DurationFilter.ALL,
    val orientation: OrientationFilter = OrientationFilter.ALL,
    val includeGifs: Boolean = true,
    val excludeReposts: Boolean = false,
    val sort: VideoSortOrder = VideoSortOrder.DEFAULT,
) {
    val isDefault: Boolean get() = this == VideoFilterCriteria()

    fun nextDuration(): VideoFilterCriteria = copy(duration = DurationFilter.entries.let { it[(it.indexOf(duration) + 1) % it.size] })
    fun nextOrientation(): VideoFilterCriteria = copy(orientation = OrientationFilter.entries.let { it[(it.indexOf(orientation) + 1) % it.size] })
    fun nextSort(): VideoFilterCriteria = copy(sort = VideoSortOrder.entries.let { it[(it.indexOf(sort) + 1) % it.size] })
}

/** Pure filter/sort rules. Missing metadata never satisfies a narrowing filter. */
object VideoFilterRules {
    const val SHORT_UNDER_MS = 30_000L
    const val MEDIUM_MAX_MS = 180_000L
    const val LONG_MAX_MS = 600_000L

    fun primaryVideo(post: Post): MediaAttachment? = post.media.firstOrNull { it is Video || it is AnimatedGif }

    /** Only real videos carry a duration; animated GIFs have no duration metadata. */
    fun durationMs(post: Post): Long? = (primaryVideo(post) as? Video)?.durationMs

    fun matchesDuration(post: Post, filter: DurationFilter): Boolean {
        if (filter == DurationFilter.ALL) return true
        val duration = durationMs(post) ?: return false
        return when (filter) {
            DurationFilter.ALL -> true
            DurationFilter.SHORT -> duration < SHORT_UNDER_MS
            DurationFilter.MEDIUM -> duration in SHORT_UNDER_MS..MEDIUM_MAX_MS
            DurationFilter.LONG -> duration > MEDIUM_MAX_MS && duration <= LONG_MAX_MS
            DurationFilter.VERY_LONG -> duration > LONG_MAX_MS
        }
    }

    fun matchesOrientation(post: Post, filter: OrientationFilter): Boolean {
        if (filter == OrientationFilter.ALL) return true
        val media = primaryVideo(post) ?: return false
        val width = media.width ?: return false
        val height = media.height ?: return false
        return when (filter) {
            OrientationFilter.ALL -> true
            OrientationFilter.LANDSCAPE -> width > height
            OrientationFilter.PORTRAIT -> height > width
        }
    }

    fun matches(post: Post, criteria: VideoFilterCriteria): Boolean {
        if (criteria.excludeReposts && post.repostedPostId != null) return false
        if (!criteria.includeGifs && post.media.any { it is AnimatedGif }) return false
        return matchesDuration(post, criteria.duration) && matchesOrientation(post, criteria.orientation)
    }

    /** Stable ordering: ties and missing values keep timeline order. */
    fun sort(posts: List<Post>, order: VideoSortOrder): List<Post> = when (order) {
        VideoSortOrder.DEFAULT -> posts
        VideoSortOrder.DURATION_DESC -> posts.sortedByDescending { durationMs(it) ?: -1L }
        VideoSortOrder.DURATION_ASC -> posts.sortedBy { durationMs(it) ?: Long.MAX_VALUE }
        VideoSortOrder.LIKES_DESC -> posts.sortedByDescending { it.likeCount ?: -1L }
    }
}

class FilterAndSortVideos {
    operator fun invoke(posts: List<Post>, criteria: VideoFilterCriteria): List<Post> =
        VideoFilterRules.sort(posts.filter { VideoFilterRules.matches(it, criteria) }, criteria.sort)
}

/** Stable string form of the chip bar state for local preference storage; invalid input yields null. */
object VideoFilterCodec {
    private const val SEPARATOR = "|"

    fun encode(criteria: VideoFilterCriteria): String = listOf(
        criteria.duration.name,
        criteria.orientation.name,
        criteria.includeGifs.toString(),
        criteria.excludeReposts.toString(),
        criteria.sort.name,
    ).joinToString(SEPARATOR)

    fun decode(raw: String?): VideoFilterCriteria? {
        val parts = raw?.split(SEPARATOR) ?: return null
        if (parts.size != 5) return null
        return runCatching {
            VideoFilterCriteria(
                duration = DurationFilter.valueOf(parts[0]),
                orientation = OrientationFilter.valueOf(parts[1]),
                includeGifs = parts[2].toBooleanStrict(),
                excludeReposts = parts[3].toBooleanStrict(),
                sort = VideoSortOrder.valueOf(parts[4]),
            )
        }.getOrNull()
    }
}
