package io.github.tancan1998.xviewtv.core.domain

import kotlin.math.abs

enum class SwipeDirection { NEXT, PREVIOUS }

/** Final outcome of a vertical swipe against the current queue boundaries. */
enum class SwipeOutcome { NEXT, PREVIOUS, AT_LAST, AT_FIRST }

/**
 * Pure vertical-swipe gesture rules for phone playback: vertical dominance plus either enough
 * translation (72dp) or an obvious fling. Shared by the view and unit tests.
 */
object PlaybackSwipePolicy {
    const val THRESHOLD_DP = 72f
    const val MIN_FLING_DP = 48f
    const val FLING_DP_PER_MS = 0.5f
    const val HINT_FRACTION = 0.5f
    const val DOMINANCE = 1.5f
    const val FLING_DOMINANCE = 1.2f

    /** Resolves a completed vertical gesture, or null when it is not a clear vertical swipe. */
    fun direction(dxPx: Float, dyPx: Float, durationMs: Long, density: Float, enabled: Boolean = true): SwipeDirection? {
        if (!enabled || density <= 0f) return null
        val dx = abs(dxPx) / density
        val dy = abs(dyPx) / density
        if (dy <= 0f) return null
        val distance = dy >= THRESHOLD_DP && dy > dx * DOMINANCE
        val fling = durationMs > 0 && dy >= MIN_FLING_DP && dy > dx * FLING_DOMINANCE &&
            dy / durationMs >= FLING_DP_PER_MS
        if (!distance && !fling) return null
        return if (dyPx < 0f) SwipeDirection.NEXT else SwipeDirection.PREVIOUS
    }

    /** Partial hint shown while the finger is still down (half the threshold, vertical dominant). */
    fun hint(dxPx: Float, dyPx: Float, density: Float, enabled: Boolean = true): SwipeDirection? {
        if (!enabled || density <= 0f) return null
        val dx = abs(dxPx) / density
        val dy = abs(dyPx) / density
        if (dy < THRESHOLD_DP * HINT_FRACTION || dy <= dx * FLING_DOMINANCE) return null
        return if (dyPx < 0f) SwipeDirection.NEXT else SwipeDirection.PREVIOUS
    }

    fun resolve(direction: SwipeDirection, hasNext: Boolean, hasPrevious: Boolean): SwipeOutcome = when {
        direction == SwipeDirection.NEXT && hasNext -> SwipeOutcome.NEXT
        direction == SwipeDirection.NEXT -> SwipeOutcome.AT_LAST
        hasPrevious -> SwipeOutcome.PREVIOUS
        else -> SwipeOutcome.AT_FIRST
    }
}
