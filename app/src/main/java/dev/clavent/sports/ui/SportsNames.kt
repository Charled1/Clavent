package dev.clavent.sports.ui

import androidx.annotation.StringRes
import dev.clavent.R
import dev.clavent.sports.Game
import dev.clavent.sports.GameState
import dev.clavent.sports.NotifyLevel
import dev.clavent.sports.Off
import dev.clavent.sports.Sport

/**
 * The clock line of a live game: volleyball shows the set ("3. set"), basketball the quarter ("3. çeyrek 4:12", "3. çeyrek bitti", "Uzatma 2:10");
 * football and finished games keep the source's own clock.
 */
fun periodClock(
    g: Game,
    text: (Int, Array<Any>) -> String,
): String {
    if (g.sport == Sport.FOOTBALL || g.state != GameState.LIVE || g.period == 0) return g.clock
    if (g.sport == Sport.VOLLEYBALL) return text(if (g.breakAfter) R.string.sports_set_end else R.string.sports_set, arrayOf(g.period))
    return when {
        g.breakAfter && g.period <= 4 -> text(R.string.sports_quarter_end, arrayOf(g.period))
        g.period > 4 -> text(R.string.sports_overtime, arrayOf(g.clock))
        else -> text(R.string.sports_quarter, arrayOf(g.period, g.clock))
    }
}

@StringRes
fun offName(off: Off): Int =
    when (off) {
        Off.POSTPONED -> R.string.sports_off_postponed
        Off.CANCELLED -> R.string.sports_off_cancelled
        Off.SUSPENDED -> R.string.sports_off_suspended
    }

@StringRes
fun sportName(s: Sport): Int =
    when (s) {
        Sport.FOOTBALL -> R.string.sport_football
        Sport.BASKETBALL -> R.string.sport_basketball
        Sport.VOLLEYBALL -> R.string.sport_volleyball
    }

/** What the chosen alert level brings for each sport (ADR-0046 notification defaults; Orion t3: follows the chip). */
@StringRes
fun alertsHint(
    s: Sport,
    level: NotifyLevel,
): Int =
    when (level) {
        NotifyLevel.OFF -> R.string.sports_alerts_hint_off
        NotifyLevel.DEFAULT ->
            when (s) {
                Sport.FOOTBALL -> R.string.sports_alerts_hint_football
                Sport.BASKETBALL -> R.string.sports_alerts_hint_basketball
                Sport.VOLLEYBALL -> R.string.sports_alerts_hint_volleyball
            }
        NotifyLevel.EVERY ->
            when (s) {
                Sport.FOOTBALL -> R.string.sports_alerts_hint_football_every
                Sport.BASKETBALL -> R.string.sports_alerts_hint_basketball_every
                Sport.VOLLEYBALL -> R.string.sports_alerts_hint_volleyball_every
            }
    }

@StringRes
fun notifyName(n: NotifyLevel): Int =
    when (n) {
        NotifyLevel.OFF -> R.string.sports_notify_off
        NotifyLevel.DEFAULT -> R.string.sports_notify_default
        NotifyLevel.EVERY -> R.string.sports_notify_every
    }
