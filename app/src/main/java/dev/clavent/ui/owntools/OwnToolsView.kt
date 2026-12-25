package dev.clavent.ui.owntools

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.tools.own.OwnRun
import dev.clavent.tools.own.OwnShelf
import dev.clavent.tools.own.OwnTool
import dev.clavent.ui.memory.MemoryClock
import dev.clavent.ui.settings.PlainActs
import dev.clavent.ui.settings.PlainAsk
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.SentenceWord
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.WordSentence

internal class OwnToolActs(
    val open: (String) -> Unit = {},
    /** The user's yes to exactly the text on the screen. */
    val approve: (OwnTool) -> Unit = {},
    val turnDown: (String) -> Unit = {},
    val turnOn: (String, Boolean) -> Unit = { _, _ -> },
    val back: (String, Int) -> Unit = { _, _ -> },
    val remove: (String) -> Unit = {},
    val copy: (String) -> Unit = {},
    /** How many new tools a week it may write by night; 0 is off. */
    val perWeek: (Int) -> Unit = {},
)

/** Kendi aletlerim (maketler-9): what waits for an answer first, then every tool with its last jobs. */
@Composable
internal fun OwnToolsView(
    shelves: List<OwnShelf>,
    acts: OwnToolActs,
    night: NightUi = NightUi(),
    now: Long = System.currentTimeMillis(),
) {
    val waiting = shelves.filter { it.waiting != null }
    val (resting, live) = shelves.filter { it.live != null }.partition { it.rests(now) }
    Column(Modifier.fillMaxWidth()) {
        val using = live.count { it.on }
        MoneyHeadline(
            listOfNotNull(
                if (live.isEmpty()) {
                    stringResource(
                        if (resting.isEmpty()) R.string.own_none else R.string.own_all_rest,
                    ).takeIf { waiting.isEmpty() }
                } else {
                    pluralStringResource(R.plurals.own_head, using, using)
                },
                pluralStringResource(R.plurals.own_head_waiting, waiting.size, waiting.size).takeIf { waiting.isNotEmpty() },
            ).joinToString(" "),
        )
        MoneyText(stringResource(R.string.own_what))
        if (waiting.isNotEmpty()) {
            MoneySection(stringResource(R.string.own_waiting)) {
                waiting.forEachIndexed { i, shelf ->
                    val tool = shelf.waiting ?: return@forEachIndexed
                    MoneyLine(
                        if (shelf.live == null) tool.name else stringResource(R.string.own_new_version, tool.name),
                        tool.about,
                        action = stringResource(R.string.about_look),
                        onAction = { acts.open(shelf.id) },
                        onClick = { acts.open(shelf.id) },
                        last = i == waiting.lastIndex,
                    )
                }
            }
        }
        if (live.isNotEmpty()) {
            MoneySection(stringResource(R.string.own_mine)) { live.forEach { LiveLine(it) { acts.open(it.id) } } }
        }
        if (resting.isNotEmpty()) {
            MoneySection(stringResource(R.string.own_resting), stringResource(R.string.own_resting_note)) {
                resting.forEachIndexed { i, shelf ->
                    MoneyLine(shelf.live?.name.orEmpty(), doneWords(shelf.runs), onClick = { acts.open(shelf.id) }, last = i == resting.lastIndex)
                }
            }
        }
        NightSentence(night, acts.perWeek)
        MoneyNote(stringResource(R.string.own_rule), Modifier.padding(top = Space.lg))
    }
}

@Composable
private fun LiveLine(
    shelf: OwnShelf,
    onOpen: () -> Unit,
) {
    val tool = shelf.live ?: return
    val runs = shelf.runs
    val state =
        when {
            !shelf.on -> stringResource(R.string.own_off)
            shelf.turned != null -> stringResource(R.string.own_turned_short, shelf.turned?.to ?: 0)
            else -> doneWords(runs)
        }
    Column(Modifier.fillMaxWidth()) {
        MoneyLine(tool.name, state, onClick = onOpen, last = true)
        RunMarks(runs)
    }
}

@Composable
private fun doneWords(runs: List<OwnRun>): String = if (runs.isEmpty()) stringResource(R.string.own_not_used) else pluralStringResource(R.plurals.own_done, runs.size, runs.size, runs.count { it.ok })

/** A tool that wants to be used, or its next version: what it reaches, how it was tried, its code, and the user's answer. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NewToolView(
    shelf: OwnShelf,
    acts: OwnToolActs,
    /** The job of the gap book it was written for by night. */
    job: String? = null,
) {
    val tool = shelf.waiting ?: return
    val live = shelf.live
    Column(Modifier.fillMaxWidth()) {
        MoneyHeadline(
            when {
                live != null -> stringResource(R.string.own_ask_version, tool.name)
                tool.tries.isEmpty() -> stringResource(R.string.own_ask_seed)
                else -> stringResource(R.string.own_ask)
            },
        )
        if (job != null) MoneyText(stringResource(R.string.own_for_job, job))
        MoneyText(tool.about, if (job == null) Modifier else Modifier.padding(top = Space.md))
        ToolBox(tool)
        val more = if (live == null) emptyList() else (tool.may - live.may.toSet()).map { doorWord(it) }.distinct()
        if (more.isNotEmpty()) {
            val names = more.map { stringResource(it) }.joinToString(", ")
            Text(
                stringResource(R.string.own_new_doors, names),
                Modifier.padding(top = Space.lg),
                style = MaterialTheme.typography.bodyLarge,
                color = Cp.colors.warn,
            )
        }
        if (tool.tries.isNotEmpty()) {
            MoneySection(pluralStringResource(R.plurals.own_tried, tool.tries.size, tool.tries.size), stringResource(R.string.own_tried_note)) { Trials(tool.tries) }
        }
        MoneyText(stringResource(if (tool.writes.isEmpty()) R.string.own_yes_reads else R.string.own_yes_writes), Modifier.padding(top = Space.xl))
        FlowRow(Modifier.padding(top = Space.lg), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
            CpButton(stringResource(R.string.own_yes), { acts.approve(tool) })
            TextButton(onClick = { acts.turnDown(shelf.id) }) { Text(stringResource(R.string.own_no), color = Cp.colors.labelSecondary) }
        }
        Code(tool, acts.copy)
    }
}

/** One tool in use: how its jobs went, what it reaches, its versions, and the ways to stop it. */
@Composable
internal fun OwnToolView(
    shelf: OwnShelf,
    clock: MemoryClock,
    acts: OwnToolActs,
) {
    val tool = shelf.live ?: return
    val runs = shelf.runs
    Column(Modifier.fillMaxWidth()) {
        Text(tool.name, Modifier.padding(top = Space.md), style = MaterialTheme.typography.titleMedium, color = Cp.colors.labelSecondary)
        MoneyHeadline(if (runs.isEmpty()) stringResource(R.string.own_first_job) else pluralStringResource(R.plurals.own_done, runs.size, runs.size, runs.count { it.ok }))
        MoneyText(tool.about)
        RunBars(runs, clock)
        Health(shelf)
        runs.lastOrNull { !it.ok }?.let { LastStop(it, clock) }
        MoneySection(stringResource(R.string.own_how)) { ToolBox(tool) }
        Code(tool, acts.copy)
        Versions(shelf, clock, acts)
        val word = SentenceWord(stringResource(if (shelf.on) R.string.own_using else R.string.own_using_not)) { acts.turnOn(shelf.id, !shelf.on) }
        WordSentence(stringResource(R.string.own_say), listOf(word), MaterialTheme.typography.bodyLarge, Modifier.padding(top = Space.xxl))
        PlainAsk(stringResource(R.string.own_remove), stringResource(R.string.own_remove_desc), stringResource(R.string.own_remove_do), last = true) { acts.remove(shelf.id) }
    }
}

/** Said only when something happened: the store went back a version, or there is none to go back to. */
@Composable
private fun Health(shelf: OwnShelf) {
    val turn = shelf.turned
    val said =
        when {
            turn != null -> stringResource(R.string.own_turned, turn.from, turn.to)
            shelf.stumbles -> stringResource(R.string.own_stumbles)
            else -> return
        }
    Text(said, Modifier.padding(top = Space.lg), style = MaterialTheme.typography.bodyLarge, color = Cp.colors.warn)
}

@Composable
private fun LastStop(
    run: OwnRun,
    clock: MemoryClock,
) = MoneySection(stringResource(R.string.own_stop, clock.day(run.at))) {
    MoneyText(run.why)
    if (run.wrote.isEmpty()) MoneyNote(stringResource(R.string.own_stop_note))
}

@Composable
private fun Versions(
    shelf: OwnShelf,
    clock: MemoryClock,
    acts: OwnToolActs,
) {
    val live = shelf.live ?: return
    if (shelf.older.isEmpty()) return

    @Composable
    fun about(tool: OwnTool): String {
        val runs = shelf.runs.filter { it.version == tool.version }
        val done = if (runs.isEmpty()) null else pluralStringResource(R.plurals.own_done, runs.size, runs.size, runs.count { it.ok })
        return listOfNotNull(clock.day(tool.writtenAt), done).joinToString(", ")
    }
    MoneySection(stringResource(R.string.own_versions)) {
        MoneyLine(stringResource(R.string.own_version, live.version), about(live) + ", " + stringResource(R.string.own_version_live))
        shelf.older.forEachIndexed { i, old ->
            MoneyLine(
                stringResource(R.string.own_version, old.version),
                about(old),
                action = stringResource(R.string.own_version_back),
                onAction = { acts.back(shelf.id, old.version) },
                last = i == shelf.older.lastIndex,
            )
        }
    }
}

/** The whole text the user says yes to, closed until asked for. */
@Composable
private fun Code(
    tool: OwnTool,
    onCopy: (String) -> Unit,
) {
    var open by rememberSaveable(tool.id, tool.version) { mutableStateOf(false) }
    val text = tool.code.trim() + "\n\n" + tool.check.trim()
    PlainActs {
        MoneyGo(stringResource(if (open) R.string.own_code_hide else R.string.own_code_show), Modifier) { open = !open }
        if (open) MoneyGo(stringResource(R.string.gaps_up_copy), Modifier) { onCopy(text) }
    }
    if (open) {
        SelectionContainer {
            Text(
                text,
                Modifier.fillMaxWidth().padding(top = Space.sm).clip(Radius.md).background(Cp.colors.bgModule).padding(Space.lg),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = Cp.colors.labelPrimary,
            )
        }
    }
}
