package dev.clavent.keepalive

import java.time.Instant
import java.time.ZoneId

/** Everything affecting either the private or public version of the foreground notification. */
internal data class DashboardPost(
    val full: Boolean,
    val prefs: DashPrefs,
    val facts: DashFacts,
    val services: String,
    val notice: String,
    val locales: String,
)

/** AccountSync accepts automatic snapshots only during the first five seconds of the trading day. */
internal class DayStartSchedule(private val zone: ZoneId) {
    private var retryAt = 0L

    fun waitMs(now: Long): Long {
        val date = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
        if (now - start < WINDOW_MS) return (retryAt - now).coerceAtLeast(0L)
        return date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - now
    }

    fun record(
        at: Long,
        captured: Boolean,
    ) {
        retryAt = at + if (captured) WINDOW_MS else RETRY_MS
    }

    private companion object {
        const val WINDOW_MS = 5_000L
        const val RETRY_MS = 1_000L
    }
}
