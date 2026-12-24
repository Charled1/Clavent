package dev.clavent.ui.gaps

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.memory.Gap
import dev.clavent.tools.own.OwnAttempt
import dev.clavent.tools.own.OwnNight
import dev.clavent.tools.own.OwnNightRules
import dev.clavent.tools.own.OwnShelf
import dev.clavent.ui.owntools.NightRows
import dev.clavent.ui.owntools.Trials
import dev.clavent.ui.settings.PlainActs
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import java.util.Locale

/** What the night's tool writer did for the jobs of the book (ADR-0109). */
internal data class GapNights(
    val attempts: List<OwnAttempt> = emptyList(),
    val shelves: List<OwnShelf> = emptyList(),
    /** The gap a tool is being written for right now. */
    val writing: String? = null,
    val perWeek: Int = OwnNightRules.PER_WEEK,
) {
    fun attempt(gap: Gap): OwnAttempt? = attempts.firstOrNull { it.need == gap.id }

    /** The agent could not write it, or may not: only an update closes it then. */
    fun leftToUpdate(gap: Gap): Boolean {
        val attempt = attempt(gap)
        return if (attempt == null || attempt.tool.isEmpty()) attempt?.gaveUp == true || perWeek == 0 else shelves.none { it.id == attempt.tool && it.shown != null }
    }
}

/** What comes next for a job a small tool would close: tonight's try, how the nights went, or the tool itself. */
@Composable
internal fun ToolNext(
    gap: Gap,
    night: GapNights,
    acts: GapActs,
) {
    val attempt = night.attempt(gap)
    val shelf = attempt?.tool?.takeIf { it.isNotEmpty() }?.let { id -> night.shelves.firstOrNull { it.id == id } }
    val nights = attempt?.nights.orEmpty()
    val name = shelf?.shown?.name.orEmpty()
    Column(Modifier.fillMaxWidth().padding(top = Space.xl, bottom = Space.lg)) {
        when {
            night.writing == gap.id -> Said(stringResource(R.string.gap_tool_writing), stringResource(R.string.gap_tool_writing_body))
            attempt != null && attempt.tool.isNotEmpty() -> {
                val seen = shelf?.shown != null
                val (title, body) =
                    when {
                        !seen -> R.string.gap_tool_refused to stringResource(R.string.gap_tool_refused_body)
                        shelf?.live == null -> R.string.gap_tool_done to stringResource(R.string.gap_tool_done_body, name)
                        else -> R.string.gap_tool_live to stringResource(R.string.gap_tool_live_body, name)
                    }
                Said(stringResource(title), body)
                if (seen) {
                    MoneyGo(stringResource(if (shelf?.live == null) R.string.gap_tool_decide else R.string.gap_tool_open), Modifier) { acts.tool(attempt.tool) }
                } else {
                    Write(gap, night, acts, R.string.gap_write_again)
                }
            }
            attempt?.gaveUp == true -> {
                if (attempt.closed.isNotEmpty()) {
                    Said(stringResource(R.string.gap_tool_closed), attempt.closed)
                } else {
                    Said(pluralStringResource(R.plurals.gap_tool_gave_up, nights.size, nights.size), stringResource(R.string.gap_tool_gave_up_body))
                    Nights(nights)
                }
                Write(gap, night, acts, R.string.gap_write_again, list = true)
            }
            nights.isNotEmpty() -> {
                Said(stringResource(R.string.gap_tool_trying), stringResource(if (night.perWeek == 0) R.string.gap_tool_off else R.string.gap_tool_trying_body))
                Nights(nights)
                Write(gap, night, acts, R.string.gap_write_now)
            }
            else -> {
                val body =
                    when {
                        night.perWeek == 0 -> R.string.gap_tool_off
                        gap.misses.size < OwnNightRules.MISSES -> R.string.gap_tool_once
                        else -> R.string.gap_tool_night
                    }
                Said(stringResource(R.string.gap_tool_title), stringResource(body))
                Write(gap, night, acts, R.string.gap_write_now)
            }
        }
    }
}

@Composable
private fun Said(
    title: String,
    body: String,
) {
    Text(title, style = MaterialTheme.typography.titleMedium, color = Cp.colors.labelPrimary)
    MoneyText(body)
}

/** One job at a time is written for; the others wait without a button. */
@Composable
private fun Write(
    gap: Gap,
    night: GapNights,
    acts: GapActs,
    word: Int,
    list: Boolean = false,
) = PlainActs {
    if (night.writing == null) MoneyGo(stringResource(word), Modifier) { acts.write(gap) }
    if (list) MoneyGo(stringResource(R.string.gaps_open_list), Modifier, onClick = acts.updates)
}

/** Every night as a row of its trials, then the last one's jobs by name and what stopped it. */
@Composable
private fun Nights(nights: List<OwnNight>) {
    NightRows(nights)
    val last = nights.last()
    if (last.tries.isNotEmpty()) Trials(last.tries)
    if (last.blind || last.why.isNotEmpty()) {
        MoneySection(stringResource(R.string.gap_night_why)) {
            if (last.blind) MoneyText(stringResource(R.string.gap_night_blind)) else MoneyNote(last.why.asSentence())
        }
    }
}

/** The check's own words start small; on the page they stand as a sentence. */
private fun String.asSentence() = replaceFirstChar { it.titlecase(Locale.getDefault()) }

/** The line of the update list about the tool: that one would do, or that writing it did not work. */
@Composable
internal fun toolLine(attempt: OwnAttempt?): String {
    if (attempt?.gaveUp != true) return stringResource(R.string.gaps_up_tool)
    val last = attempt.nights.lastOrNull()
    val why = attempt.closed.ifEmpty { if (last?.blind == true) stringResource(R.string.gap_night_blind) else last?.why.orEmpty() }
    return stringResource(R.string.gaps_up_gave_up, why)
}
