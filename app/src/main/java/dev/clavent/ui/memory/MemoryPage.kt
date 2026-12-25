package dev.clavent.ui.memory

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.memory.Lesson
import dev.clavent.memory.UserMemory
import dev.clavent.memory.UserMemoryStore
import dev.clavent.navpaths.NavPath
import dev.clavent.navpaths.RouteState
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.SentenceWord
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.WordChoices
import dev.clavent.ui.theme.WordSentence

/** How chats are learned from. */
internal data class LearnWays(
    val learns: Boolean,
    val silently: Boolean,
    val uses: Boolean,
)

/** What is kept of the screens the user looks at (ADR-0013); off unless the user turned it on. */
internal data class SeenWays(
    val on: Boolean,
    val paused: Boolean = false,
    val keepDays: Int = 0,
    val excluded: Int = 0,
    val digest: Boolean = false,
    val digesting: Boolean = false,
)

internal data class MemoryUi(
    val memories: List<UserMemory>,
    val routes: List<NavPath>,
    val lessons: List<Lesson>,
    val lessonsOn: Boolean,
    val learn: LearnWays,
    val seen: SeenWays,
    val clock: MemoryClock,
    val appName: (String) -> String = { it },
    /** How many kinds of work are still open in the book of gaps. */
    val gaps: Int = 0,
    /** How many tools of its own the agent uses. */
    val tools: Int = 0,
)

internal class MemoryActs(
    val note: NoteActs = NoteActs(),
    val forgetThese: (List<UserMemory>) -> Unit = {},
    val route: (NavPath) -> Unit = {},
    val forgetRoute: (NavPath) -> Unit = {},
    val lessonsOn: (Boolean) -> Unit = {},
    val forgetLesson: (Lesson) -> Unit = {},
    val forgetLessons: () -> Unit = {},
    val learn: (LearnWays) -> Unit = {},
    val seen: SeenActs = SeenActs(),
    val gaps: () -> Unit = {},
    val tools: () -> Unit = {},
    val export: () -> Unit = {},
    val forgetAll: () -> Unit = {},
    /** Null when it was written down, otherwise why not. */
    val tell: (String) -> Int? = { null },
)

internal class SeenActs(
    val on: (Boolean) -> Unit = {},
    val pauseHour: () -> Unit = {},
    val pause: () -> Unit = {},
    val resume: () -> Unit = {},
    val keep: (Int) -> Unit = {},
    val apps: () -> Unit = {},
    val digest: (Boolean) -> Unit = {},
    val digestNow: () -> Unit = {},
    val last: () -> Unit = {},
    val deleteToday: () -> Unit = {},
    val deleteAll: () -> Unit = {},
)

/** Hafıza (maketler-8): a piece of writing about the user instead of a list of records; everything opens in place. */
@Composable
internal fun MemoryPageView(
    ui: MemoryUi,
    acts: MemoryActs,
    open: String? = null,
    onOpen: (String?) -> Unit = {},
    search: @Composable () -> Unit = {},
) {
    val you = aboutYou(ui.memories, ui.clock.nowMs)
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.page).padding(bottom = Space.xxl)) {
            MoneyHeadline(stringResource(if (ui.memories.isEmpty()) R.string.about_none else R.string.about_title))
            if (ui.memories.isEmpty()) MoneyText(stringResource(R.string.about_none_desc))
            Box(Modifier.padding(top = Space.md)) { search() }
            if (you.facts.isNotEmpty()) {
                MoneySection(stringResource(R.string.about_facts)) { AboutYouText(you.facts, you.fading, ui.clock, open, onOpen, acts.note) }
            }
            if (you.wishes.isNotEmpty()) {
                MoneySection(stringResource(R.string.about_wishes)) { AboutYouText(you.wishes, you.fading, ui.clock, open, onOpen, acts.note) }
            }
            Column(Modifier.padding(top = Space.xl)) {
                Fading(ui, you, acts)
                WorkNotes(ui, you, open, onOpen, acts)
                Routes(ui, acts)
                LessonLines(ui, acts)
                MoneyLine(
                    if (ui.gaps == 0) stringResource(R.string.gaps_title) else pluralStringResource(R.plurals.gaps_memory, ui.gaps, ui.gaps),
                    stringResource(R.string.gaps_memory_desc),
                    action = stringResource(R.string.about_look),
                    onAction = acts.gaps,
                    onClick = acts.gaps,
                )
                MoneyLine(
                    if (ui.tools == 0) stringResource(R.string.own_title) else pluralStringResource(R.plurals.own_memory, ui.tools, ui.tools),
                    stringResource(R.string.own_what),
                    action = stringResource(R.string.about_look),
                    onAction = acts.tools,
                    onClick = acts.tools,
                )
            }
            HowILearn(ui.learn, acts.learn)
            WhatISee(ui.seen, acts.seen)
            MoneyNote(stringResource(R.string.about_private), Modifier.padding(top = Space.lg))
            if (ui.memories.isNotEmpty()) {
                SideBySide {
                    MoneyGo(stringResource(R.string.memory_export), Modifier, onClick = acts.export)
                    MoneyGo(stringResource(R.string.about_forget_all), Modifier, color = Cp.colors.error, onClick = acts.forgetAll)
                }
            }
        }
        TellMe(acts.tell)
    }
}

/** A line that opens what it counts, right under itself. */
@Composable
internal fun OpensHere(
    title: String,
    detail: String,
    tag: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    var open by rememberSaveable(tag) { mutableStateOf(false) }
    Column(Modifier.testTag(tag)) {
        MoneyLine(title, detail, action = stringResource(if (open) R.string.about_close else R.string.about_look), onAction = { open = !open }, onClick = { open = !open }, last = true)
        if (open) Column(Modifier.padding(start = Space.lg, bottom = Space.md), content = content)
        HorizontalDivider(color = Cp.colors.border)
    }
}

@Composable
private fun Fading(
    ui: MemoryUi,
    you: AboutYou,
    acts: MemoryActs,
) {
    if (ui.memories.size >= UserMemoryStore.MAX_ITEMS) {
        Text(stringResource(R.string.learning_full), Modifier.padding(vertical = Space.sm), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.warn)
    }
    val gone = ui.memories.filter { it.id in you.fading }
    if (gone.isEmpty()) return
    OpensHere(pluralStringResource(R.plurals.about_fading, gone.size, gone.size), stringResource(R.string.about_fading_desc), "memory-fading") {
        gone.forEach { m ->
            MoneyLine(asSentence(m.text, ui.clock.locale), action = stringResource(R.string.learning_forget), onAction = { acts.note.forget(m) }, last = true)
        }
        if (gone.size > 1) MoneyGo(stringResource(R.string.about_forget_these), Modifier, color = Cp.colors.error) { acts.forgetThese(gone) }
    }
}

@Composable
private fun WorkNotes(
    ui: MemoryUi,
    you: AboutYou,
    open: String?,
    onOpen: (String?) -> Unit,
    acts: MemoryActs,
) {
    val n = you.work.size
    if (n == 0) return
    OpensHere(pluralStringResource(R.plurals.about_work, n, n), stringResource(R.string.about_work_desc), "memory-work") {
        AboutYouText(you.work, you.fading, ui.clock, open, onOpen, acts.note)
    }
}

@Composable
private fun Routes(
    ui: MemoryUi,
    acts: MemoryActs,
) {
    if (ui.routes.isEmpty()) return
    val n = ui.routes.size
    OpensHere(pluralStringResource(R.plurals.about_routes, n, n), stringResource(R.string.about_routes_desc), "memory-routes") {
        ui.routes.forEach { r ->
            val off = r.state == RouteState.SUSPENDED
            Column(Modifier.padding(vertical = Space.sm)) {
                Text(stringResource(R.string.about_route, ui.appName(r.pkg), r.request), style = MaterialTheme.typography.bodyLarge, color = Cp.colors.labelPrimary)
                r.labels().takeIf { it.isNotEmpty() }?.let { Text(it.joinToString(", "), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary) }
                Text(
                    stringResource(
                        when (r.state) {
                            RouteState.TRIAL -> R.string.about_route_trial
                            RouteState.ACTIVE -> R.string.about_route_used
                            RouteState.SUSPENDED -> R.string.about_route_off
                        },
                        ui.clock.day(r.lastUsedAt),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (off) Cp.colors.warn else Cp.colors.labelTertiary,
                )
                Row {
                    MoneyGo(stringResource(if (off) R.string.about_route_on else R.string.about_route_stop), Modifier.padding(end = Space.xl)) { acts.route(r) }
                    MoneyGo(stringResource(R.string.learning_forget), Modifier, color = Cp.colors.labelTertiary) { acts.forgetRoute(r) }
                }
            }
        }
    }
}

/** "Sohbetlerden kendim öğreniyorum ve sormadan kaydediyorum." Each word is its own switch. */
@Composable
private fun HowILearn(
    ways: LearnWays,
    onChange: (LearnWays) -> Unit,
) {
    val uses = SentenceWord(stringResource(if (ways.uses) R.string.learn_uses else R.string.learn_uses_not)) { onChange(ways.copy(uses = !ways.uses)) }
    val learns = SentenceWord(stringResource(if (ways.learns) R.string.learn_self else R.string.learn_self_not)) { onChange(ways.copy(learns = !ways.learns)) }
    val silently = SentenceWord(stringResource(if (ways.silently) R.string.learn_silently else R.string.learn_asking)) { onChange(ways.copy(silently = !ways.silently)) }
    MoneySection(stringResource(R.string.learn_title)) {
        WordSentence(
            stringResource(if (ways.learns) R.string.learn_say else R.string.learn_say_off),
            if (ways.learns) listOf(learns, silently, uses) else listOf(learns, uses),
            MaterialTheme.typography.bodyLarge.copy(lineHeight = SAY_LINE),
            Modifier.testTag("memory-learn"),
        )
    }
}

private enum class SeenWord { KEEP, PAUSE }

private val KEEPS = listOf(7, 30, 90, 0)

@Composable
private fun WhatISee(
    ways: SeenWays,
    acts: SeenActs,
) {
    var choosing by rememberSaveable { mutableStateOf<SeenWord?>(null) }

    fun toggle(w: SeenWord) {
        choosing = w.takeIf { it != choosing }
    }
    MoneySection(stringResource(R.string.seen_title)) {
        val style = MaterialTheme.typography.bodyLarge.copy(lineHeight = SAY_LINE)
        val tagged = Modifier.testTag("memory-seen")
        val main = SentenceWord(stringResource(if (ways.on) R.string.seen_kept else R.string.seen_not)) { acts.on(!ways.on) }
        if (!ways.on) {
            WordSentence(stringResource(R.string.seen_say_off), listOf(main), style, tagged)
            return@MoneySection
        }
        val keeps = KEEPS.map { keepText(it) }
        val words =
            listOf(
                main,
                SentenceWord(keepText(ways.keepDays)) { toggle(SeenWord.KEEP) },
                SentenceWord(if (ways.excluded == 0) stringResource(R.string.seen_every_app) else pluralStringResource(R.plurals.seen_but, ways.excluded, ways.excluded), acts.apps),
                SentenceWord(stringResource(if (ways.digest) R.string.seen_digest else R.string.seen_digest_not)) { acts.digest(!ways.digest) },
            )
        WordSentence(stringResource(R.string.seen_say), words, style, tagged)
        if (choosing == SeenWord.KEEP) {
            WordChoices(keeps, KEEPS.indexOf(ways.keepDays)) {
                acts.keep(KEEPS[it])
                choosing = null
            }
        }
        if (ways.paused) {
            WordSentence(stringResource(R.string.seen_paused), listOf(SentenceWord(stringResource(R.string.seen_go_on), acts.resume)), style, Modifier.padding(top = Space.sm), Cp.colors.warn)
        } else {
            SideBySide {
                MoneyGo(stringResource(R.string.mem_pause_title), Modifier) { toggle(SeenWord.PAUSE) }
                if (ways.digest) MoneyGo(stringResource(R.string.mem_show_summary), Modifier, onClick = acts.last)
                if (ways.digest && !ways.digesting) MoneyGo(stringResource(R.string.mem_digest_now), Modifier, onClick = acts.digestNow)
            }
            if (choosing == SeenWord.PAUSE) {
                WordChoices(listOf(stringResource(R.string.seen_pause_hour), stringResource(R.string.seen_pause_off)), -1) {
                    if (it == 0) acts.pauseHour() else acts.pause()
                    choosing = null
                }
            }
        }
        if (ways.digesting) MoneyNote(stringResource(R.string.mem_digest_working))
        SideBySide {
            MoneyGo(stringResource(R.string.seen_delete_today), Modifier, color = Cp.colors.error, onClick = acts.deleteToday)
            MoneyGo(stringResource(R.string.seen_delete_all), Modifier, color = Cp.colors.error, onClick = acts.deleteAll)
        }
    }
}

/** Actions on one line, going on to the next when the letters are large. */
@Composable
private fun SideBySide(content: @Composable () -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.xl)) { content() }

@Composable
private fun keepText(days: Int): String = if (days == 0) stringResource(R.string.seen_forever) else pluralStringResource(R.plurals.seen_for_days, days, days)

/** One thing about the user, written down as it is. */
@Composable
private fun TellMe(tell: (String) -> Int?) {
    val c = Cp.colors
    var text by rememberSaveable { mutableStateOf("") }
    var problem by rememberSaveable { mutableStateOf<Int?>(null) }

    fun send() {
        if (text.isBlank()) return
        problem = tell(text)
        if (problem == null) text = ""
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.sm)) {
        problem?.let { Text(stringResource(it), Modifier.padding(start = Space.lg, bottom = Space.xs), style = MaterialTheme.typography.bodySmall, color = c.error) }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(Radius.lg).background(c.bgModule).padding(start = Space.lg, end = Space.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val hint = stringResource(R.string.about_tell)
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (text.isEmpty()) Text(hint, style = MaterialTheme.typography.bodyLarge, color = c.labelTertiary)
                BasicTextField(
                    text,
                    {
                        text = it.take(UserMemoryStore.MAX_TEXT_CHARS)
                        problem = null
                    },
                    Modifier.fillMaxWidth().padding(vertical = Space.md).semantics { contentDescription = hint }.testTag("memory-tell"),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.labelPrimary),
                    cursorBrush = SolidColor(c.accent),
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { send() }),
                )
            }
            if (text.isNotBlank()) {
                CpIconButton(CpIcons.ArrowUp, stringResource(R.string.dialog_save), { send() }, tint = c.onAccent, container = c.accent, visibleSize = 38.dp)
            }
        }
    }
}
