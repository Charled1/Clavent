package dev.clavent.ui.gaps

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.memory.Gap
import dev.clavent.memory.GapStanding
import dev.clavent.ui.memory.MemoryClock
import dev.clavent.ui.settings.PlainActs
import dev.clavent.ui.settings.PlainAsk
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.SentenceWord
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.WordSentence

private const val WINDOW_MS = 28 * 86_400_000L

internal data class GapsUi(
    val gaps: List<Gap>,
    val on: Boolean,
    val clock: MemoryClock,
    val night: GapNights = GapNights(),
)

internal class GapActs(
    val open: (Gap) -> Unit = {},
    /** Opens where the user can give what [Gap.grant] names; null when there is no such page. */
    val give: (Gap) -> (() -> Unit)? = { null },
    val updates: () -> Unit = {},
    val writes: (Boolean) -> Unit = {},
    val clear: () -> Unit = {},
    val delete: (Gap) -> Unit = {},
    /** Writes a tool for this one now. */
    val write: (Gap) -> Unit = {},
    /** Opens the tool written for it. */
    val tool: (String) -> Unit = {},
    val share: (String) -> Unit = {},
    val copy: (String) -> Unit = {},
)

/** The ones a new part of the app would close, the most wanted first; one that needs a tool only when the agent cannot write it. */
internal fun List<Gap>.waitingForUpdate(night: GapNights): List<Gap> =
    filter { it.standing == GapStanding.NEEDS_APP || (it.standing == GapStanding.NEEDS_TOOL && night.leftToUpdate(it)) }.sortedByDescending { it.misses.size }

/** Eksik defteri (maketler-9): what could not be done in the last four weeks, a line for each, and what would close it. */
@Composable
internal fun GapBookView(
    ui: GapsUi,
    acts: GapActs,
) {
    val from = ui.clock.nowMs - WINDOW_MS
    val (recent, older) = ui.gaps.partition { it.lastAt >= from }
    Column(Modifier.fillMaxWidth()) {
        Opening(ui.gaps, recent, from)
        if (recent.isNotEmpty()) GapLinesChart(recent, ui.clock, from, acts.open)
        ToClose(ui, acts)
        if (older.isNotEmpty()) {
            MoneySection(stringResource(R.string.gaps_older)) {
                older.forEachIndexed { i, g ->
                    MoneyLine(g.name, standingWord(g.standing).first + ", " + ui.clock.day(g.lastAt), onClick = { acts.open(g) }, last = i == older.lastIndex)
                }
            }
        }
        val word = SentenceWord(stringResource(if (ui.on) R.string.gaps_writing else R.string.gaps_writing_not)) { acts.writes(!ui.on) }
        WordSentence(
            stringResource(R.string.gaps_say),
            listOf(word),
            MaterialTheme.typography.bodyLarge,
            Modifier.padding(top = Space.xxl),
        )
        MoneyNote(stringResource(R.string.gaps_private))
        if (ui.gaps.isNotEmpty()) {
            PlainAsk(stringResource(R.string.gaps_clear), stringResource(R.string.gaps_clear_desc), stringResource(R.string.gaps_clear_do), last = true, onConfirm = acts.clear)
        }
    }
}

@Composable
private fun Opening(
    all: List<Gap>,
    recent: List<Gap>,
    from: Long,
) {
    if (all.isEmpty()) {
        EmptyGapLines()
        MoneyHeadline(stringResource(R.string.gaps_none))
        MoneyText(stringResource(R.string.gaps_none_desc))
        return
    }
    val missed = recent.count { g -> g.misses.any { it >= from } }
    val works = recent.count { it.standing == GapStanding.WORKS }
    val said = recent.sumOf { g -> g.misses.count { it >= from } }
    val head = if (missed == 0) stringResource(R.string.gaps_head_quiet) else pluralStringResource(R.plurals.gaps_head, missed, missed)
    MoneyHeadline(if (works == 0) head else head + " " + pluralStringResource(R.plurals.gaps_head_works, works, works))
    if (said > 0) MoneyText(pluralStringResource(R.plurals.gaps_said, said, said))
}

/** What the user can do so that lines end: give something, or hand the list to whoever builds the app. */
@Composable
private fun ToClose(
    ui: GapsUi,
    acts: GapActs,
) {
    val yours = ui.gaps.filter { it.standing == GapStanding.NEEDS_USER }
    val waiting = ui.gaps.waitingForUpdate(ui.night).size
    if (yours.isEmpty() && waiting == 0) return
    MoneySection(stringResource(R.string.gaps_close)) {
        yours.forEachIndexed { i, g ->
            val give = acts.give(g)
            MoneyLine(
                g.missing,
                g.name,
                action = stringResource(if (give != null) R.string.gaps_give else R.string.about_look),
                onAction = give ?: { acts.open(g) },
                onClick = { acts.open(g) },
                last = waiting == 0 && i == yours.lastIndex,
            )
        }
        if (waiting > 0) {
            MoneyLine(
                pluralStringResource(R.plurals.gaps_waiting, waiting, waiting),
                stringResource(R.string.gaps_waiting_desc),
                action = stringResource(R.string.gaps_open_list),
                onAction = acts.updates,
                onClick = acts.updates,
                last = true,
            )
        }
    }
}

/** One gap: which ways were tried, where each ended, and what is missing. */
@Composable
internal fun GapView(
    gap: Gap,
    clock: MemoryClock,
    acts: GapActs,
    night: GapNights = GapNights(),
) {
    val c = Cp.colors
    val standing = gap.standing
    Column(Modifier.fillMaxWidth()) {
        Text(gap.name, Modifier.padding(top = Space.md), style = MaterialTheme.typography.titleMedium, color = c.labelSecondary)
        val tried = gap.tried.size
        MoneyHeadline(
            when {
                standing == GapStanding.WORKS -> stringResource(R.string.gap_works_head)
                standing == GapStanding.WORKED_ONCE -> stringResource(R.string.gap_once_head)
                standing == GapStanding.NEVER -> stringResource(R.string.gap_never_head)
                standing == GapStanding.NEEDS_USER -> stringResource(R.string.gap_user_head)
                tried == 0 -> stringResource(R.string.gap_tried_none)
                else -> pluralStringResource(R.plurals.gap_tried, tried, tried)
            },
        )
        MoneyText(stringResource(R.string.gap_missed_days, days(gap.misses, clock)))
        if (gap.hits.isNotEmpty()) MoneyText(stringResource(R.string.gap_done_days, days(gap.hits, clock)))
        val lacks =
            when (standing) {
                GapStanding.NEEDS_USER -> stringResource(R.string.gap_lacks_user) to c.warn
                GapStanding.NEVER -> stringResource(R.string.gap_lacks_never) to c.labelTertiary
                GapStanding.WORKS, GapStanding.WORKED_ONCE -> stringResource(R.string.gap_lacked) to c.success
                else -> stringResource(R.string.gap_lacks) to c.accentText
            }
        DeadEnds(gap.tried, gap.missing, lacks.first, lacks.second)
        if (standing == GapStanding.NEEDS_TOOL) ToolNext(gap, night, acts) else WhatNext(gap, acts)
        PlainAsk(stringResource(R.string.gap_delete), stringResource(R.string.gap_delete_desc), stringResource(R.string.gap_delete_do), last = true) { acts.delete(gap) }
    }
}

/** At most the last few days; an older one says nothing more. */
private fun days(
    at: List<Long>,
    clock: MemoryClock,
): String = at.map(clock::day).distinct().takeLast(DAYS_SHOWN).joinToString(", ")

private const val DAYS_SHOWN = 6

@Composable
private fun WhatNext(
    gap: Gap,
    acts: GapActs,
) {
    val (title, body) =
        when (gap.standing) {
            GapStanding.WORKS, GapStanding.NEEDS_TOOL -> return
            GapStanding.WORKED_ONCE -> null to R.string.gap_once_body
            GapStanding.NEEDS_APP -> R.string.gap_app_title to R.string.gap_app_body
            GapStanding.NEEDS_USER -> R.string.gap_user_title to if (gap.grant == "login") R.string.gap_login_body else R.string.gap_user_body
            GapStanding.NEVER -> null to R.string.gap_never_body
        }
    Column(Modifier.padding(top = Space.xl, bottom = Space.lg)) {
        if (title != null) Text(stringResource(title), style = MaterialTheme.typography.titleMedium, color = Cp.colors.labelPrimary)
        MoneyText(stringResource(body))
        when (gap.standing) {
            GapStanding.NEEDS_APP -> MoneyGo(stringResource(R.string.gaps_open_list), Modifier, onClick = acts.updates)
            GapStanding.NEEDS_USER -> acts.give(gap)?.let { MoneyGo(stringResource(R.string.gaps_give), Modifier, onClick = it) }
            else -> Unit
        }
    }
}

/** Güncelleme listesi: the exact text that can be handed over, and what an update has closed. */
@Composable
internal fun GapUpdatesView(
    ui: GapsUi,
    acts: GapActs,
) {
    val waiting = ui.gaps.waitingForUpdate(ui.night)
    val closed = ui.gaps.filter { it.standing == GapStanding.WORKS }
    Column(Modifier.fillMaxWidth()) {
        MoneyHeadline(
            if (waiting.isEmpty()) stringResource(R.string.gaps_up_none) else pluralStringResource(R.plurals.gaps_up_head, waiting.size, waiting.size),
        )
        if (waiting.isNotEmpty()) {
            MoneyText(stringResource(R.string.gaps_up_desc))
            val text = updateText(waiting, ui.clock, ui.night)
            SelectionContainer {
                Text(
                    text,
                    Modifier.fillMaxWidth().padding(top = Space.md).clip(Radius.md).background(Cp.colors.bgModule).padding(Space.lg),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Cp.colors.labelPrimary,
                )
            }
            MoneyNote(stringResource(R.string.gaps_up_note))
            PlainActs {
                MoneyGo(stringResource(R.string.gaps_up_share), Modifier) { acts.share(text) }
                MoneyGo(stringResource(R.string.gaps_up_copy), Modifier) { acts.copy(text) }
            }
        }
        if (closed.isNotEmpty()) {
            MoneySection(stringResource(R.string.gaps_up_closed)) {
                closed.forEachIndexed { i, g ->
                    MoneyLine(
                        g.name,
                        stringResource(R.string.gaps_up_closed_line, g.misses.size, ui.clock.day(g.worksSince ?: g.lastAt)),
                        onClick = { acts.open(g) },
                        last = i == closed.lastIndex,
                    )
                }
            }
        }
    }
}

/** [gaps] as the text the user hands over: only what the page shows. */
@Composable
internal fun updateText(
    gaps: List<Gap>,
    clock: MemoryClock,
    night: GapNights = GapNights(),
): String =
    gaps.mapIndexed { i, g ->
        val stops = g.tried.map { it.stop }.filter { it.isNotBlank() }
        listOfNotNull(
            "${i + 1}. ${g.name}",
            stringResource(R.string.gaps_up_times, g.misses.size, clock.day(g.misses.max())),
            stringResource(R.string.gaps_up_tried, g.tried.joinToString(", ") { it.how }).takeIf { g.tried.isNotEmpty() },
            stringResource(R.string.gaps_up_stop, stops.joinToString(", ")).takeIf { stops.isNotEmpty() },
            stringResource(R.string.gaps_up_need, g.missing),
            if (g.standing == GapStanding.NEEDS_TOOL) toolLine(night.attempt(g)) else null,
        ).joinToString("\n")
    }.joinToString("\n\n")
