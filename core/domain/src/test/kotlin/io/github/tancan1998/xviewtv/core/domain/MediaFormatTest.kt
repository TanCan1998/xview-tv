package io.github.tancan1998.xviewtv.core.domain

import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class MediaFormatTest {
    @Test fun durationBadgeUsesMinutesUntilOneHour() {
        assertEquals("0:05", MediaFormat.duration(5_000))
        assertEquals("1:02", MediaFormat.duration(62_500))
        assertEquals("59:59", MediaFormat.duration(3_599_000))
        assertEquals("1:00:00", MediaFormat.duration(3_600_000))
        assertEquals("2:03:04", MediaFormat.duration(7_384_000))
    }

    @Test fun unknownOrNegativeDurationIsOmitted() {
        assertNull(MediaFormat.duration(null))
        assertNull(MediaFormat.duration(-1))
        assertEquals("0:00", MediaFormat.clock(-500))
    }

    @Test fun compactCountsRoundToOneDecimal() {
        assertEquals("999", MediaFormat.compactCount(999))
        assertEquals("1K", MediaFormat.compactCount(1_000))
        assertEquals("1.2K", MediaFormat.compactCount(1_250))
        assertEquals("3.4M", MediaFormat.compactCount(3_400_000))
        assertNull(MediaFormat.compactCount(null))
        assertNull(MediaFormat.compactCount(-1))
    }

    @Test fun relativeAgeBucketsMinutesHoursAndDays() {
        val now = Instant.parse("2026-01-10T00:00:00Z")
        assertEquals(RelativeAge(0, RelativeUnit.MINUTE), MediaFormat.relativeAge(now.minusSeconds(30), now))
        assertEquals(RelativeAge(5, RelativeUnit.MINUTE), MediaFormat.relativeAge(now.minusSeconds(5 * 60L), now))
        assertEquals(RelativeAge(2, RelativeUnit.HOUR), MediaFormat.relativeAge(now.minusSeconds(2 * 3600L), now))
        assertEquals(RelativeAge(3, RelativeUnit.DAY), MediaFormat.relativeAge(now.minusSeconds(3 * 86400L), now))
    }

    @Test fun smallClockSkewIsAcceptedButFutureTimestampsAreRejected() {
        val now = Instant.parse("2026-01-10T00:00:00Z")
        assertEquals(RelativeAge(0, RelativeUnit.MINUTE), MediaFormat.relativeAge(now.plusSeconds(30), now))
        assertNull(MediaFormat.relativeAge(now.plusSeconds(120), now))
    }
}
