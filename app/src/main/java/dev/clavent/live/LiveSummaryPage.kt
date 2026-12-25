package dev.clavent.live

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.mcp.Effect
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Space

/** A request that surely ended the way it should. Anything else is told as unfinished. */
internal val LiveDone.finished get() = effect == Effect.CHANGED || effect == Effect.NO_CHANGE || effect == Effect.SWITCHED_APP

/** The whole talk on one strip, what was asked, and what stayed undone. */
@Composable
internal fun LiveSummaryView(
    summary: LiveSummary,
    onChat: () -> Unit,
) {
    val (done, open) = summary.done.partition { it.finished }
    val work = summary.tape.filter { it.lane == LiveLane.HANDS || it.lane == LiveLane.TAKEN }
    var picked by remember(summary) { mutableStateOf(work.lastOrNull()) }
    Column(Modifier.fillMaxWidth()) {
        MoneyHeadline(
            when {
                summary.done.isEmpty() -> stringResource(R.string.live_sum_none)
                open.isEmpty() -> pluralStringResource(R.plurals.live_sum_done, done.size, done.size)
                else -> pluralStringResource(R.plurals.live_sum_open, open.size, open.size)
            },
        )
        val seconds = (summary.activeMs / 1_000).toInt()
        MoneyText(
            if (seconds < MINUTE) {
                pluralStringResource(R.plurals.live_sum_seconds, seconds, seconds)
            } else {
                pluralStringResource(R.plurals.live_sum_minutes, seconds / MINUTE, seconds / MINUTE)
            },
        )
        if (summary.tape.isNotEmpty()) {
            LiveStrip(
                summary.tape,
                summary.tape.first().from,
                summary.tape.maxOf { it.to ?: it.from },
                stringResource(R.string.live_strip),
                Modifier.padding(top = Space.xl),
                picked = picked,
                onPick = { picked = it },
            )
            Column(Modifier.heightIn(min = 48.dp).padding(top = Space.sm)) {
                picked?.let { span ->
                    MoneyText(if (span.lane == LiveLane.TAKEN) stringResource(R.string.live_sum_yours) else span.label.ifBlank { stringResource(R.string.live_thinking) })
                    if (work.size > 1) MoneyNote(stringResource(R.string.live_sum_tap))
                }
            }
        }
        if (open.isNotEmpty()) {
            MoneySection(stringResource(R.string.live_sum_left), stringResource(R.string.live_sum_left_sub)) {
                open.forEachIndexed { i, it -> MoneyLine(it.label, stringResource(why(it.effect)), last = i == open.lastIndex) }
            }
        }
        if (done.isNotEmpty()) {
            MoneySection(stringResource(R.string.live_sum_did)) { done.forEachIndexed { i, it -> MoneyLine(it.label, last = i == done.lastIndex) } }
        }
        CpButton(stringResource(R.string.live_to_chat), onChat, Modifier.fillMaxWidth().padding(top = Space.xl))
    }
}

private fun why(effect: Effect) =
    when (effect) {
        Effect.NEEDS_USER -> R.string.live_why_you
        Effect.FAILED -> R.string.live_why_failed
        else -> R.string.live_why_cut
    }

private const val MINUTE = 60
