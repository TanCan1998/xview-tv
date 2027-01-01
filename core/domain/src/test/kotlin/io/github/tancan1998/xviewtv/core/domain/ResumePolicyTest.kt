package io.github.tancan1998.xviewtv.core.domain

import org.junit.Assert.*
import org.junit.Test

class ResumePolicyTest {
    @Test fun endBehaviorParsesKnownNamesAndFallsBackToAutoNext() {
        assertEquals(EndBehavior.AUTO_NEXT, PlaybackPolicy.endBehavior(null))
        assertEquals(EndBehavior.AUTO_NEXT, PlaybackPolicy.endBehavior("bogus"))
        EndBehavior.entries.forEach { assertEquals(it, PlaybackPolicy.endBehavior(it.name)) }
    }

    @Test fun qualityPreferenceParsesKnownNamesAndFallsBackToAuto() {
        assertEquals(QualityPreference.AUTO, PlaybackPolicy.qualityPreference(null))
        assertEquals(QualityPreference.AUTO, PlaybackPolicy.qualityPreference("ULTRA"))
        assertEquals(QualityPreference.HIGHEST, PlaybackPolicy.qualityPreference("HIGHEST"))
        assertEquals(QualityPreference.DATA_SAVER, PlaybackPolicy.qualityPreference("DATA_SAVER"))
    }

    @Test fun animatedGifsAlwaysLoopAndLoopOneKeepsOtherVideos() {
        assertTrue(PlaybackPolicy.loops(EndBehavior.STOP, animatedGif = true))
        assertTrue(PlaybackPolicy.loops(EndBehavior.LOOP_ONE, animatedGif = false))
        assertFalse(PlaybackPolicy.loops(EndBehavior.AUTO_NEXT, animatedGif = false))
        assertFalse(PlaybackPolicy.loops(EndBehavior.STOP, animatedGif = false))
    }

    @Test fun speedsAcceptOnlyCatalogValues() {
        assertEquals(1.0f, PlaybackPolicy.speed(1.0f), .001f)
        assertEquals(.75f, PlaybackPolicy.speed(.75f), .001f)
        assertEquals(1.0f, PlaybackPolicy.speed(1.37f), .001f)
        assertEquals(6, PlaybackPolicy.speeds.size)
    }

    @Test fun resumeRequiresMeaningfulPositionAndRemainingTime() {
        assertFalse(ResumePolicy.shouldRemember(5_000, 60_000))
        assertTrue(ResumePolicy.shouldRemember(5_001, 60_000))
        assertFalse(ResumePolicy.shouldRemember(55_000, 60_000))
        assertFalse(ResumePolicy.shouldRemember(30_000, 0))
    }

    @Test fun resumeTargetOnlyAcceptsInRangePositions() {
        assertNull(ResumePolicy.resumeTarget(null, 60_000))
        assertNull(ResumePolicy.resumeTarget(0, 60_000))
        assertEquals(30_000L, ResumePolicy.resumeTarget(30_000, 60_000))
        assertNull(ResumePolicy.resumeTarget(60_000, 60_000))
        assertEquals(30_000L, ResumePolicy.resumeTarget(30_000, 0))
    }

    @Test fun resumeCacheEvictsLeastRecentlyUsedEntries() {
        val cache = ResumePositions(capacity = 3)
        cache.put("a", 1000); cache.put("b", 2000); cache.put("c", 3000)
        assertEquals(1000L, cache.get("a"))
        cache.put("d", 4000)
        assertEquals(3, cache.size())
        assertEquals(1000L, cache.get("a"))
        assertNull(cache.get("b"))
        assertFalse(cache.put("e", 0))
        cache.clear(); assertEquals(0, cache.size())
    }
}
