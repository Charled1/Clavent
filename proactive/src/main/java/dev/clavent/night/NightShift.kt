package dev.clavent.night

import dev.clavent.proactive.R
import dev.clavent.proactive.CardSource
import dev.clavent.proactive.ProactiveCard
import dev.clavent.proactive.Route
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** What the night run found. [eventTimes]: today's calendar start times ("HH:mm"), null without calendar access. */
data class NightChecks(
    val engine: Boolean,
    val mcp: Boolean,
    val shizuku: Boolean,
    val eventTimes: List<String>?,
)

/**
 * Tasarım 5 güven · gece vardiyası: once a night, 01:00–06:00, only on the charger with the screen off, Clavent checks
 * itself and looks at today; the result is one quiet morning card (problems too: user ruling 6.2, no night alerts).
 * Model-free and read-only: it writes nothing but the card.
 */
object NightShift {
    const val KIND = "night_shift"
    private const val FROM_HOUR = 1
    private const val UNTIL_HOUR = 6
    private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")

    fun shouldRun(
        now: ZonedDateTime,
        enabled: Boolean,
        charging: Boolean,
        idle: Boolean,
        lastRun: LocalDate?,
    ): Boolean = enabled && charging && idle && now.hour in FROM_HOUR until UNTIL_HOUR && lastRun != now.toLocalDate()

    fun lines(
        c: NightChecks,
        text: (Int, List<Any>) -> String,
    ): List<String> =
        buildList {
            if (!c.engine) add(text(R.string.night_engine_down, emptyList()))
            if (!c.mcp) add(text(R.string.night_mcp_down, emptyList()))
            if (!c.shizuku) add(text(R.string.night_shizuku_down, emptyList()))
            if (isEmpty()) add(text(R.string.night_all_good, emptyList()))
            c.eventTimes?.let { times ->
                add(if (times.isEmpty()) text(R.string.night_no_events, emptyList()) else text(R.string.night_events, listOf(times.size, times.first())))
            }
        }

    fun card(
        now: ZonedDateTime,
        lines: List<String>,
        text: (Int, List<Any>) -> String,
    ) = ProactiveCard(
        id = "night:${now.toLocalDate()}",
        source = CardSource.RULE,
        kind = KIND,
        title = text(R.string.night_card_title, listOf(CLOCK.format(now))),
        body = lines.joinToString("\n"),
        prompt = null,
        createdAt = now.toInstant().toEpochMilli(),
        route = Route.FEED,
    )
}
