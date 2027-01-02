package dev.clavent.ui.pc

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.pc.PcAnswer
import dev.clavent.pc.PcAsk
import dev.clavent.pc.PcFolder
import dev.clavent.pc.PcLink
import dev.clavent.pc.PcState
import dev.clavent.pc.PcTrial
import dev.clavent.pc.PcTrialTool
import dev.clavent.pc.PcView
import dev.clavent.pc.PcWork
import dev.clavent.pc.TrialNow
import dev.clavent.pc.TrialStep
import dev.clavent.ui.SharedApproval
import dev.clavent.ui.futures.ConfirmGate
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpChip
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val LOOK_MS = 3_000L

/** How a try can have ended; what it still lacked means nothing once the app is no longer offered. */
private val ENDS = setOf(TrialStep.WELL, TrialStep.FELL, TrialStep.REFUSED, TrialStep.OURS, TrialStep.GONE)
private const val DONE_SHOWN = 4

internal class PcActs(
    val back: () -> Unit = {},
    val paste: () -> Unit = {},
    val pair: (Boolean) -> Unit = {},
    val answer: (PcAsk, Boolean, Long) -> Unit = { _, _, _ -> },
    val tell: (PcAsk, List<PcAnswer>) -> Unit = { _, _ -> },
    val open: (PcWork?) -> Unit = {},
    val say: (Long, String) -> Unit = { _, _ -> },
    val stop: (Long) -> Unit = {},
    val begin: (PcFolder, String) -> Unit = { _, _ -> },
    val trial: (PcTrial, Boolean) -> Unit = { _, _ -> },
    val forget: () -> Unit = {},
)

/** Bilgisayarım (ADR-0149): who works at the user's computer this moment, and what they want to know. */
@Composable
internal fun PcScreen(
    app: ClaventApp,
    onBack: () -> Unit,
) {
    val desk = app.pc.desk
    val state by desk.state.collectAsState()
    val trial by app.pc.apps.state.collectAsState()
    val context = LocalContext.current
    val payTitle = stringResource(R.string.pc_pay_confirm)
    var badPaste by rememberSaveable { mutableStateOf(false) }
    DisposableEffect(Unit) {
        app.pc.shown = true
        onDispose {
            app.pc.shown = false
            app.pc.apps.seen()
        }
    }
    LaunchedEffect(state.pair?.id) {
        while (state.pair != null) {
            desk.look()
            delay(LOOK_MS)
        }
    }
    // The card before an install belongs where the user said yes, not only in the chat and the notifications.
    val cards by app.approvals.pending.collectAsState()
    SharedApproval(cards.firstOrNull { it.tool == PcTrialTool.NAME }, app.approvals, dialog = true)
    PcScreenView(
        state,
        trial,
        badPaste,
        PcActs(
            back = onBack,
            paste = { badPaste = !desk.offer(context.copied()) },
            pair = { yes -> if (yes) app.scope.launch { desk.accept() } else desk.refuse() },
            answer = { ask, yes, work ->
                app.scope.launch {
                    // Money is never one tap away, here as at the computer.
                    val sure = !yes || !ask.pays || (context as? ComponentActivity)?.let { ConfirmGate.confirm(it, payTitle, ask.head) } == true
                    if (sure) desk.answer(ask, yes, work)
                }
            },
            tell = { ask, answers -> app.scope.launch { desk.tell(ask, answers) } },
            open = { work -> if (work == null) desk.close() else app.scope.launch { desk.open(work) } },
            say = { work, text -> app.scope.launch { desk.say(work, text) } },
            stop = { work -> app.scope.launch { desk.stop(work) } },
            begin = { folder, text -> app.scope.launch { desk.begin(folder, text) } },
            trial = { t, yes -> app.scope.launch { if (yes) app.pc.apps.run(t) else desk.trial(t.id, false) } },
            forget = desk::forget,
        ),
    )
}

private fun Context.copied(): String? = getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()

@Composable
internal fun PcScreenView(
    state: PcState,
    trial: TrialNow?,
    badPaste: Boolean,
    acts: PcActs,
) {
    val work = state.work.takeIf { state.offer == null && state.pair != null }
    val view = state.view ?: PcView()
    val home = state.offer == null && state.pair != null && work == null
    var beginning by rememberSaveable { mutableStateOf(false) }
    val back = { if (work != null) acts.open(null) else acts.back() }
    BackHandler(enabled = work != null, onBack = back)
    Column(Modifier.fillMaxSize()) {
        CpTopBar(
            stringResource(R.string.pc_title),
            subtitle = state.pair?.name?.takeIf { state.offer == null },
            leading = { CpIconButton(CpIcons.ArrowBack, stringResource(R.string.back), back, tint = Cp.colors.labelPrimary) },
            actions = { if (home) More(view, acts) },
        )
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.page).padding(bottom = Space.xl)) {
            val offer = state.offer
            when {
                offer != null -> Offer(offer, state, acts)
                state.pair == null -> Doorstep(badPaste, acts)
                work != null -> PcJobView(work, state, acts)
                else -> Home(state, view, trial, acts)
            }
        }
        if (work != null) {
            SayBar(work.id, state.sending) { acts.say(work.id, it) }
        } else if (home && view.folders.isNotEmpty() && view.agent.isNotBlank()) {
            NewJobBar { beginning = true }
        }
    }
    if (beginning) NewJobSheet(view, { beginning = false }, acts)
}

@Composable
private fun More(
    view: PcView,
    acts: PcActs,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    var leaving by rememberSaveable { mutableStateOf(false) }
    Box {
        CpIconButton(CpIcons.MoreVertical, stringResource(R.string.history_actions), { open = true }, tint = Cp.colors.labelPrimary)
        DropdownMenu(open, { open = false }) {
            if (view.works.any { w -> w.lanes.any { it.busy } }) {
                DropdownMenuItem({ Text(stringResource(R.string.pc_stop_all)) }, {
                    open = false
                    acts.stop(0)
                })
            }
            DropdownMenuItem({ Text(stringResource(R.string.pc_forget), color = Cp.colors.error) }, {
                open = false
                leaving = true
            })
        }
    }
    if (leaving) {
        AlertDialog(
            onDismissRequest = { leaving = false },
            title = { Text(stringResource(R.string.pc_forget)) },
            text = { Text(stringResource(R.string.pc_forget_ask)) },
            confirmButton = {
                CpButton(stringResource(R.string.pc_forget), {
                    leaving = false
                    acts.forget()
                }, danger = true)
            },
            dismissButton = { CpButton(stringResource(R.string.dialog_cancel), { leaving = false }, primary = false) },
        )
    }
}

@Composable
private fun ColumnScope.Doorstep(
    badPaste: Boolean,
    acts: PcActs,
) {
    PcScene(listOf(Seat("clavent", Mood.ASLEEP)))
    Headline(AnnotatedString(stringResource(R.string.pc_head_none)))
    listOf(R.string.pc_step_one, R.string.pc_step_two, R.string.pc_step_three).forEachIndexed { i, step ->
        Row(Modifier.fillMaxWidth().padding(top = if (i == 0) Space.xl else Space.md), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
            Text("${i + 1}", Modifier.size(Space.xl), style = MaterialTheme.typography.titleMedium, color = Cp.colors.accentText)
            Text(stringResource(step), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = Cp.colors.labelSecondary)
        }
    }
    CpButton(stringResource(R.string.pc_paste), acts.paste, Modifier.fillMaxWidth().padding(top = Space.xl), primary = false)
    if (badPaste) Warn(stringResource(R.string.pc_paste_bad))
    Under(stringResource(R.string.pc_note_none))
}

@Composable
private fun ColumnScope.Offer(
    offer: PcLink,
    state: PcState,
    acts: PcActs,
) {
    PcScene(listOf(Seat("clavent", Mood.ASKING)))
    Headline(AnnotatedString(stringResource(R.string.pc_offer, offer.name.ifBlank { offer.at.first() })))
    Under(stringResource(R.string.pc_offer_text))
    if (state.noPair) Warn(stringResource(R.string.pc_pair_failed))
    YesNo(stringResource(R.string.pc_pair), stringResource(R.string.dialog_cancel), state.pairing) { acts.pair(it) }
}

/** The one question of the page: what can be answered here comes before what only the computer may answer. */
private fun firstAsk(works: List<PcWork>): Pair<PcWork, PcAsk>? = works.flatMap { w -> w.asks.map { w to it } }.minByOrNull { (_, a) -> if (a.kind == "here") 1 else 0 }

@Composable
private fun ColumnScope.Home(
    state: PcState,
    view: PcView,
    trial: TrialNow?,
    acts: PcActs,
) {
    val ask = firstAsk(view.works)
    val offer = view.trials.firstOrNull().takeIf { ask == null }
    val running = view.works.filter { w -> w.lanes.any { it.busy } }
    PcScene(seats(view.works, ask?.second?.look ?: offer?.look, state.away).ifEmpty { listOf(Seat("clavent", Mood.ASLEEP)) })
    if (state.away && (ask != null || offer != null)) Warn(stringResource(R.string.pc_away, state.pair?.name.orEmpty()))
    state.word?.let { PcWordLine(it) }
    // The offer leaves the list when it is over, and the user still wants to know how it went.
    if (ask == null && offer == null) trial?.takeIf { it.step in ENDS }?.let { Under(trialWords(it)) }
    when {
        ask != null -> {
            Headline(AnnotatedString(ask.second.head))
            // The talk behind the question may be what helps to answer it.
            Text(
                ask.first.title,
                Modifier.align(
                    Alignment.CenterHorizontally,
                ).clickable(role = Role.Button, onClickLabel = stringResource(R.string.pc_see_job)) { acts.open(ask.first) }.heightIn(min = Space.touch).wrapContentHeight(),
                style = MaterialTheme.typography.labelLarge,
                color = Cp.colors.accentText,
                textAlign = TextAlign.Center,
            )
            PcAskBody(ask.second, ask.first, state.sending, acts)
            val more = view.works.sumOf { it.asks.size } - 1
            if (more > 0) Under(pluralStringResource(R.plurals.pc_more_asks, more, more))
        }
        offer != null -> TrialAsk(offer, trial, acts)
        // Out of sight, nobody can say what they do there now.
        state.away -> {
            Headline(AnnotatedString(stringResource(R.string.pc_door_away, state.pair?.name.orEmpty())))
            Under(stringResource(if (view.works.isEmpty()) R.string.pc_away_why else R.string.pc_away_list))
        }
        running.isNotEmpty() -> {
            Headline(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = Cp.colors.accentText)) { append(pluralStringResource(R.plurals.pc_running, running.size, running.size)) }
                    append(" " + stringResource(R.string.pc_under_way))
                },
            )
            Under(stringResource(R.string.pc_quiet))
        }
        else -> {
            Headline(AnnotatedString(stringResource(R.string.pc_idle)))
            Under(stringResource(if (view.folders.isEmpty() || view.agent.isBlank()) R.string.pc_idle_cannot else R.string.pc_idle_note))
        }
    }
    val rest = view.works.filter { it !== ask?.first }
    val (over, going) = rest.partition { it.asks.isEmpty() && (it.state == "done" || it.state == "open") }
    Column(Modifier.padding(top = Space.lg)) { going.forEach { w -> PcJobRow(w, view.now) { acts.open(w) } } }
    view.trials.filter { it !== offer }.forEach { TrialAsk(it, trial, acts) }
    if (over.isNotEmpty()) Over(over, view.now, acts)
}

@Composable
private fun TrialAsk(
    offer: PcTrial,
    trial: TrialNow?,
    acts: PcActs,
) {
    Headline(AnnotatedString(stringResource(R.string.pc_trial, offer.who, offer.name)))
    PcTrialBody(offer, trial?.takeIf { it.id == offer.id }, acts)
}

@Composable
private fun Over(
    works: List<PcWork>,
    now: Long,
    acts: PcActs,
) {
    var all by rememberSaveable { mutableStateOf(false) }
    Text(stringResource(R.string.pc_over), Modifier.padding(top = Space.lg, bottom = Space.xs).semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = Cp.colors.labelTertiary)
    (if (all) works else works.take(DONE_SHOWN)).forEach { w -> PcJobRow(w, now) { acts.open(w) } }
    if (!all && works.size > DONE_SHOWN) {
        Text(
            stringResource(R.string.pc_over_all, works.size),
            Modifier.clickable(role = Role.Button) { all = true }.heightIn(min = Space.touch).padding(vertical = Space.md),
            style = MaterialTheme.typography.labelLarge,
            color = Cp.colors.accentText,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun NewJobSheet(
    view: PcView,
    onDone: () -> Unit,
    acts: PcActs,
) = ModalBottomSheet(onDismissRequest = onDone, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    NewJobForm(view) { folder, text ->
        acts.begin(folder, text)
        onDone()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NewJobForm(
    view: PcView,
    onBegin: (PcFolder, String) -> Unit,
) = Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.page).padding(bottom = Space.xl)) {
    var path by rememberSaveable { mutableStateOf("") }
    var text by rememberSaveable { mutableStateOf("") }
    val folder = view.folders.firstOrNull { it.path == path } ?: view.folders.first()
    Headline(AnnotatedString(stringResource(R.string.pc_new_hint)), centered = false)
    OutlinedTextField(
        text,
        { text = it },
        Modifier.fillMaxWidth().padding(top = Space.md),
        minLines = 3,
        maxLines = 8,
        placeholder = { Text(stringResource(R.string.pc_new_example)) },
        shape = Radius.md,
    )
    Text(stringResource(R.string.pc_new_where), Modifier.padding(top = Space.lg, bottom = Space.sm), style = MaterialTheme.typography.titleSmall, color = Cp.colors.labelPrimary)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        view.folders.forEach { f -> CpChip(f.name, { path = f.path }, active = f == folder) }
    }
    CpButton(stringResource(R.string.pc_begin, view.agent), { onBegin(folder, text.trim()) }, Modifier.fillMaxWidth().padding(top = Space.xl), enabled = text.isNotBlank())
}

/** One job, whole: who is at it and at what, its plan, and the talk. */
@Composable
internal fun ColumnScope.PcJobView(
    work: PcWork,
    state: PcState,
    acts: PcActs,
) {
    val lane = work.lanes.firstOrNull { it.busy } ?: work.lanes.firstOrNull()
    val ask = firstAsk(listOf(work))?.second
    val on = work.lanes.any { it.busy }
    if (state.away) Warn(stringResource(R.string.pc_away, state.pair?.name.orEmpty()))
    state.word?.let { PcWordLine(it) }
    Row(Modifier.fillMaxWidth().padding(vertical = Space.md), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.lg)) {
        GuestFace(
            (ask?.look ?: lane?.look).orEmpty(),
            64.dp,
            when {
                ask != null -> Mood.ASKING
                on -> Mood.AWAKE
                else -> Mood.ASLEEP
            },
        )
        Column(Modifier.weight(1f)) {
            Text(work.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, color = Cp.colors.labelPrimary)
            val doing =
                when {
                    ask != null -> stringResource(R.string.pc_state_asks)
                    on -> lane?.stand.orEmpty()
                    else -> stringResource(if (work.state == "open") R.string.pc_state_open else R.string.pc_state_done)
                }
            Text(doing, style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary)
            Text(
                listOfNotNull(work.folder.ifBlank { null }, lane?.ms?.takeIf { on || it >= MINUTE }?.let { lasted(it) }).joinToString(", "),
                style = MaterialTheme.typography.bodyMedium,
                color = Cp.colors.labelTertiary,
            )
        }
        if (on) {
            CpIconButton(CpIcons.Stop, stringResource(R.string.pc_stop), {
                acts.stop(work.id)
            }, enabled = !state.sending, tint = Cp.colors.labelPrimary, container = Cp.colors.bgModule, visibleSize = Space.touch)
        }
    }
    if (ask != null) {
        Headline(AnnotatedString(ask.head), centered = false)
        PcAskBody(ask, work, state.sending, acts)
    }
    work.lanes.filter { it !== lane }.forEach { l ->
        Row(Modifier.fillMaxWidth().padding(vertical = Space.xs), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
            GuestFace(l.look, 32.dp, if (l.busy) Mood.AWAKE else Mood.ASLEEP)
            Text("${l.name}: ${l.stand}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary)
        }
    }
    if (work.plan.isNotEmpty() && ask?.kind != "plan") Plan(work)
    Talk(work)
}

@Composable
private fun Plan(work: PcWork) {
    var all by rememberSaveable(work.id) { mutableStateOf(false) }
    val made = work.plan.count { it.state.isNotBlank() }
    val next = work.plan.firstOrNull { it.state.isBlank() }
    HorizontalDivider(Modifier.padding(top = Space.sm), color = Cp.colors.border)
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = stringResource(R.string.pc_plan)) { all = !all }.padding(vertical = Space.md)) {
        Row(Modifier.padding(bottom = Space.sm)) {
            Text(stringResource(R.string.pc_plan), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = Cp.colors.labelPrimary)
            Text(stringResource(R.string.pc_steps, made, work.plan.size), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelTertiary)
        }
        StepBar(made, work.plan.size)
        if (!all) {
            next?.let { Text(it.text, Modifier.padding(top = Space.sm), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary) }
        } else {
            if (work.goal.isNotBlank()) Text(work.goal, Modifier.padding(top = Space.md), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelTertiary)
            work.plan.forEachIndexed { i, s ->
                val how = stepWord(s.state)?.let { stringResource(it) }
                Text("${i + 1}. ${s.text}", Modifier.padding(top = Space.md), style = MaterialTheme.typography.bodyLarge, color = if (s === next) Cp.colors.accentText else Cp.colors.labelPrimary)
                val note = listOfNotNull(how, s.note.ifBlank { null }).joinToString(": ")
                if (note.isNotBlank()) Text(note, style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelTertiary)
            }
        }
    }
    HorizontalDivider(color = Cp.colors.border)
}

@Composable
private fun Talk(work: PcWork) =
    Column(Modifier.fillMaxWidth().padding(top = Space.lg), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
        work.talk.forEachIndexed { i, s ->
            if (s.me) {
                Box(Modifier.fillMaxWidth().padding(start = 56.dp), contentAlignment = Alignment.CenterEnd) {
                    SelectionContainer(Modifier.background(Cp.colors.bubble, Radius.bubbleUser).padding(horizontal = Space.lg, vertical = Space.md)) {
                        Text(s.text, style = MaterialTheme.typography.bodyLarge, color = Cp.colors.labelPrimary)
                    }
                }
            } else {
                // The same one going on needs neither its face nor its name again.
                val first = work.talk.getOrNull(i - 1)?.let { it.me || it.who != s.who } != false
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                    if (first) GuestFace(s.look, 32.dp, Mood.AWAKE) else Box(Modifier.size(32.dp, 1.dp))
                    Column(Modifier.weight(1f)) {
                        if (first) Text(s.who, style = MaterialTheme.typography.labelLarge, color = Cp.colors.labelTertiary)
                        SelectionContainer { Text(s.text, style = MaterialTheme.typography.bodyLarge, color = Cp.colors.labelPrimary) }
                    }
                }
            }
        }
    }

private fun stepWord(state: String) =
    when (state) {
        "done" -> R.string.pc_step_done
        "changed" -> R.string.pc_step_changed
        "skipped" -> R.string.pc_step_skipped
        else -> null
    }
