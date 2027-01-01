package io.github.tancan1998.xviewtv.core.domain

import io.github.tancan1998.xviewtv.core.model.*

/** What happens when a non-GIF video reaches its end. */
enum class EndBehavior { AUTO_NEXT, LOOP_ONE, STOP }

/** Initial quality preference for a video with multiple MP4 variants and/or HLS. */
enum class QualityPreference { AUTO, HIGHEST, DATA_SAVER }

/** Queue order follows the currently filtered feed; video navigation skips photos and never wraps. */
data class PlaybackEntry(val post: Post, val media: MediaAttachment)
object PlaybackPolicy {
    val seekChoices = listOf(5, 10, 15, 30, 60)
    val speeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
    const val AUTO_NEXT_COUNTDOWN_MS = 3000L
    fun seekSeconds(value: Int): Int = value.takeIf { it in seekChoices } ?: 10
    fun seek(position: Long, duration: Long, offset: Long): Long =
        (position + offset).coerceAtLeast(0).let { if (duration > 0) it.coerceAtMost(duration) else it }
    fun speed(value: Float): Float = speeds.firstOrNull { kotlin.math.abs(it - value) < 0.001f } ?: 1.0f
    fun endBehavior(name: String?): EndBehavior = EndBehavior.entries.firstOrNull { it.name == name } ?: EndBehavior.AUTO_NEXT
    fun qualityPreference(name: String?): QualityPreference =
        QualityPreference.entries.firstOrNull { it.name == name } ?: QualityPreference.AUTO
    /** Animated GIFs always loop; otherwise only LOOP_ONE keeps the player on one item. */
    fun loops(behavior: EndBehavior, animatedGif: Boolean): Boolean = animatedGif || behavior == EndBehavior.LOOP_ONE
    fun queue(posts: List<Post>): List<PlaybackEntry> = posts.flatMap { post -> post.media.map { PlaybackEntry(post, it) } }
    fun adjacentVideo(queue: List<PlaybackEntry>, index: Int, direction: Int): Int? {
        require(direction == -1 || direction == 1)
        var next = index + direction
        while (next in queue.indices) {
            if (queue[next].media is Video || queue[next].media is AnimatedGif) return next
            next += direction
        }
        return null
    }
}

/**
 * Account-scoped in-memory resume table. Values are keyed by post+media id and bounded by an LRU
 * capacity so long sessions never grow without bound.
 */
class ResumePositions(private val capacity: Int = 100) {
    init { require(capacity >= 1) }
    private val entries = object : LinkedHashMap<String, Long>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?) = size > capacity
    }
    @Synchronized fun get(key: String): Long? = entries[key]
    @Synchronized fun put(key: String, positionMs: Long): Boolean {
        if (key.isEmpty() || positionMs <= 0) return false
        entries[key] = positionMs
        return true
    }
    @Synchronized fun clear() { entries.clear() }
    @Synchronized fun size(): Int = entries.size
}

object ResumePolicy {
    const val MIN_POSITION_MS = 5_000L
    const val MIN_REMAINING_MS = 5_000L
    /** Remember only a meaningful mid-video position, never the first or last seconds. */
    fun shouldRemember(positionMs: Long, durationMs: Long): Boolean =
        positionMs > MIN_POSITION_MS && durationMs > 0 && durationMs - positionMs > MIN_REMAINING_MS
    /** A remembered target is used only when it still lies inside a known duration. */
    fun resumeTarget(rememberedMs: Long?, durationMs: Long): Long? =
        rememberedMs?.takeIf { it > 0 && (durationMs <= 0 || it < durationMs) }
}

/** A hold is temporary and idempotent, including cancel, repeated up, and disposal paths. */
class PlaybackBoost {
    private var original: Float? = null
    fun begin(speed: Float): Float {
        if (original == null) original = speed
        return maxOf(2f, original!! * 2f).coerceAtMost(4f)
    }
    fun end(): Float? = original.also { original = null }
    val active: Boolean get() = original != null
}
