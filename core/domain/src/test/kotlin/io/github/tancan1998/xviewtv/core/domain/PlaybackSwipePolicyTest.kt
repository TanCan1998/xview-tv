package io.github.tancan1998.xviewtv.core.domain

import org.junit.Assert.*
import org.junit.Test

class PlaybackSwipePolicyTest {
    private val density = 2f // 1dp = 2px

    @Test fun upwardSwipeBeyondThresholdSwitchesToNext() {
        assertEquals(SwipeDirection.NEXT, PlaybackSwipePolicy.direction(20f, -150f, 600L, density))
        assertEquals(SwipeDirection.PREVIOUS, PlaybackSwipePolicy.direction(-10f, 150f, 600L, density))
    }

    @Test fun shortSlowVerticalDragDoesNotSwitch() {
        // 60dp is below the 72dp threshold and the velocity is too slow for a fling.
        assertNull(PlaybackSwipePolicy.direction(0f, -120f, 900L, density))
    }

    @Test fun quickFlingSwitchesEvenBelowDistanceThreshold() {
        // 50dp in 60ms = 0.83dp/ms fling.
        assertEquals(SwipeDirection.NEXT, PlaybackSwipePolicy.direction(0f, -100f, 60L, density))
        assertEquals(SwipeDirection.PREVIOUS, PlaybackSwipePolicy.direction(0f, 100f, 60L, density))
    }

    @Test fun horizontalOrDiagonalDominantGesturesAreIgnored() {
        assertNull(PlaybackSwipePolicy.direction(200f, -150f, 300L, density))
        assertNull(PlaybackSwipePolicy.direction(0f, 0f, 100L, density))
    }

    @Test fun disabledGestureAndInvalidDensityNeverSwipe() {
        assertNull(PlaybackSwipePolicy.direction(0f, -300f, 300L, density, enabled = false))
        assertNull(PlaybackSwipePolicy.direction(0f, -300f, 300L, 0f))
    }

    @Test fun partialHintAppearsOnlyAfterHalfThreshold() {
        assertEquals(SwipeDirection.NEXT, PlaybackSwipePolicy.hint(0f, -100f, density))
        assertNull(PlaybackSwipePolicy.hint(0f, -40f, density))
        assertNull(PlaybackSwipePolicy.hint(120f, -100f, density))
    }

    @Test fun queueBoundariesResolveToEdgeOutcomes() {
        assertEquals(SwipeOutcome.NEXT, PlaybackSwipePolicy.resolve(SwipeDirection.NEXT, hasNext = true, hasPrevious = true))
        assertEquals(SwipeOutcome.AT_LAST, PlaybackSwipePolicy.resolve(SwipeDirection.NEXT, hasNext = false, hasPrevious = true))
        assertEquals(SwipeOutcome.PREVIOUS, PlaybackSwipePolicy.resolve(SwipeDirection.PREVIOUS, hasNext = true, hasPrevious = true))
        assertEquals(SwipeOutcome.AT_FIRST, PlaybackSwipePolicy.resolve(SwipeDirection.PREVIOUS, hasNext = true, hasPrevious = false))
    }
}
