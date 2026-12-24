package dev.clavent.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** How long ago something happened, in the coarse steps a chat list shows. */
sealed interface Ago {
    data object Now : Ago

    data class Minutes(val n: Int) : Ago

    data class Hours(val n: Int) : Ago

    data object Yesterday : Ago

    data class Days(val n: Int) : Ago

    data class OnDate(val date: LocalDate) : Ago
}

/** Calendar-aware: 23:00 yesterday is "yesterday" even at 07:00 today. Future times count as now. */
fun ago(
    then: Long,
    now: Long,
    zone: ZoneId,
): Ago {
    val diff = now - then
    if (diff < 60_000) return Ago.Now
    val thenDate = Instant.ofEpochMilli(then).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val days = ChronoUnit.DAYS.between(thenDate, today).toInt()
    return when {
        days == 0 && diff < 3_600_000 -> Ago.Minutes((diff / 60_000).toInt())
        days == 0 -> Ago.Hours((diff / 3_600_000).toInt())
        days == 1 -> Ago.Yesterday
        days <= 6 -> Ago.Days(days)
        else -> Ago.OnDate(thenDate)
    }
}

private val DATE = DateTimeFormatter.ofPattern("d MMM")

@Composable
fun Ago.label(): String =
    when (this) {
        Ago.Now -> stringResource(R.string.ago_now)
        is Ago.Minutes -> stringResource(R.string.ago_minutes, n)
        is Ago.Hours -> stringResource(R.string.ago_hours, n)
        Ago.Yesterday -> stringResource(R.string.ago_yesterday)
        is Ago.Days -> stringResource(R.string.ago_days, n)
        is Ago.OnDate -> date.format(DATE)
    }
