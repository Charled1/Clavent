package dev.clavent.ui.owntools

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.tools.own.OwnNight
import dev.clavent.tools.own.OwnNightRules
import dev.clavent.tools.own.OwnWork
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.SentenceWord
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.WordSentence
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.roundToInt

/** How much the night's writer may do, and what it did this month. */
internal data class NightUi(
    val perWeek: Int = OwnNightRules.PER_WEEK,
    val nights: Int = 0,
    val minutes: Int = 0,
) {
    companion object {
        private const val MINUTE_MS = 60_000.0

        fun of(
            work: List<OwnWork>,
            perWeek: Int,
            now: Long,
            zone: ZoneId,
        ): NightUi {
            fun day(at: Long) = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
            val month = work.filter { !it.byUser && YearMonth.from(day(it.at)) == YearMonth.from(day(now)) }
            return NightUi(perWeek, month.map { day(it.at) }.distinct().size, (month.sumOf { it.ms } / MINUTE_MS).roundToInt().coerceAtLeast(1))
        }
    }
}

private val COUNTS = listOf(R.string.own_night_1, R.string.own_night_2, R.string.own_night_3)

/** "Bir işi iki kez yapamazsam gece şarjdayken alet yazarım, haftada en çok iki tane." Both words change in place. */
@Composable
internal fun NightSentence(
    night: NightUi,
    onChange: (Int) -> Unit,
) {
    val on = night.perWeek > 0
    val writes = SentenceWord(stringResource(if (on) R.string.own_night_on else R.string.own_night_off)) { onChange(if (on) 0 else OwnNightRules.PER_WEEK) }
    val words =
        if (on) listOf(writes, SentenceWord(stringResource(COUNTS[night.perWeek.coerceAtMost(COUNTS.size) - 1])) { onChange(night.perWeek % OwnNightRules.MAX_PER_WEEK + 1) }) else listOf(writes)
    WordSentence(
        stringResource(if (on) R.string.own_night_say else R.string.own_night_say_off),
        words,
        MaterialTheme.typography.bodyLarge,
        Modifier.padding(top = Space.xxl),
    )
    if (night.nights > 0) {
        MoneyNote(pluralStringResource(R.plurals.own_night_cost, night.nights, night.nights, pluralStringResource(R.plurals.own_minutes, night.minutes, night.minutes)))
    }
}

/** One line a night: its trials as squares, and how many held. */
@Composable
internal fun NightRows(nights: List<OwnNight>) {
    val c = Cp.colors
    Column(Modifier.fillMaxWidth().padding(top = Space.lg)) {
        nights.forEachIndexed { i, night ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = Space.md).semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.gap_night_row, i + 1), Modifier.widthIn(min = 64.dp), style = MaterialTheme.typography.bodyMedium, color = c.labelPrimary)
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    night.tries.forEach { t -> Canvas(Modifier.size(12.dp)) { square(t.ok, c.success, c.warn) } }
                }
                val score = if (night.tries.isEmpty()) stringResource(R.string.gap_night_none) else stringResource(R.string.gap_night_score, night.tries.count { it.ok }, night.tries.size)
                Text(score, style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
            }
            HorizontalDivider(color = c.border)
        }
    }
}
