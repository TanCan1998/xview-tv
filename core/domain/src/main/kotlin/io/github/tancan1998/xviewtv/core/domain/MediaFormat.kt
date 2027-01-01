package io.github.tancan1998.xviewtv.core.domain

import java.time.Duration
import java.time.Instant
import java.util.Locale

enum class RelativeUnit { MINUTE, HOUR, DAY }
data class RelativeAge(val amount: Long, val unit: RelativeUnit)

/** Pure, locale-independent media formatting shared by cards and players. */
object MediaFormat {
    /** Duration badge: m:ss below one hour, h:mm:ss from one hour on; null when unknown. */
    fun duration(ms: Long?): String? {
        val value = ms?.takeIf { it >= 0 } ?: return null
        val totalSeconds = value / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
        else String.format(Locale.ROOT, "%d:%02d", minutes, seconds)
    }

    fun clock(ms: Long): String = duration(ms.coerceAtLeast(0)) ?: "0:00"

    /** Compact engagement counters: 999, 1.2K, 3.4M; unknown stays null so UI can omit it. */
    fun compactCount(value: Long?): String? {
        val n = value?.takeIf { it >= 0 } ?: return null
        return when {
            n < 1_000 -> n.toString()
            n < 1_000_000 -> decimal(n / 1000.0) + "K"
            else -> decimal(n / 1_000_000.0) + "M"
        }
    }

    private fun decimal(value: Double): String {
        val rounded = kotlin.math.round(value * 10) / 10
        return if (rounded == rounded.toLong().toDouble()) rounded.toLong().toString()
        else String.format(Locale.ROOT, "%.1f", rounded)
    }

    /**
     * Relative age buckets: "now" (< 1 minute), minutes, hours, then days.
     * Timestamps further than one minute in the future are rejected instead of shown as negative.
     */
    fun relativeAge(createdAt: Instant, now: Instant): RelativeAge? {
        val seconds = Duration.between(createdAt, now).seconds
        if (seconds < -60) return null
        if (seconds < 60) return RelativeAge(0, RelativeUnit.MINUTE)
        val minutes = seconds / 60
        if (minutes < 60) return RelativeAge(minutes, RelativeUnit.MINUTE)
        val hours = minutes / 60
        if (hours < 24) return RelativeAge(hours, RelativeUnit.HOUR)
        return RelativeAge(hours / 24, RelativeUnit.DAY)
    }
}
