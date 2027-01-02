package dev.clavent.ui.pc

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.pc.PcAnswer
import dev.clavent.pc.PcAsk
import dev.clavent.pc.PcState
import dev.clavent.pc.PcTrial
import dev.clavent.pc.PcWord
import dev.clavent.pc.PcWork
import dev.clavent.pc.TrialNow
import dev.clavent.pc.TrialStep
import dev.clavent.ui.ago
import dev.clavent.ui.label
import dev.clavent.ui.settings.AskChoice
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import java.time.ZoneId

private const val WIDE_TEXT = 1.3f
internal const val MINUTE = 60_000L
private const val HOUR = 60

/** How the computer stands, in one line for the doors that lead to it. */
@Composable
internal fun pcSays(state: PcState): String {
    val name = state.pair?.name ?: return stringResource(R.string.pc_door_none)
    val works = state.view?.works.orEmpty()
    val busy = works.count { w -> w.lanes.any { it.busy } }
    return when {
        state.away -> stringResource(R.string.pc_door_away, name)
        works.any { it.asks.isNotEmpty() } -> stringResource(R.string.pc_door_ask, name)
        busy > 0 -> stringResource(R.string.pc_door_busy, name, busy)
        else -> stringResource(R.string.pc_door_on, name)
    }
}

/** The way in from Ajanlar and the menu: a glance at the computer with the one that matters at it. */
@Composable
internal fun PcDoor(
    state: PcState,
    onClick: () -> Unit,
) {
    val works = state.view?.works.orEmpty()
    val seat = seats(works, works.firstNotNullOfOrNull { it.asks.firstOrNull() }?.look, state.away).firstOrNull()
    Row(
        Modifier.fillMaxWidth().padding(
            bottom = Space.sm,
        ).clip(Radius.lg).background(Cp.colors.bgModule).clickable(role = Role.Button, onClick = onClick).heightIn(min = 64.dp).padding(horizontal = Space.md, vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        GuestFace(seat?.look ?: "clavent", 40.dp, seat?.mood ?: Mood.ASLEEP)
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.pc_title), style = MaterialTheme.typography.titleMedium, color = Cp.colors.labelPrimary)
            Text(pcSays(state), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary)
        }
    }
}

@Composable
internal fun Headline(
    text: androidx.compose.ui.text.AnnotatedString,
    centered: Boolean = true,
) = Text(
    text,
    Modifier.fillMaxWidth().padding(top = Space.sm).semantics { heading() },
    style = MaterialTheme.typography.headlineSmall,
    color = Cp.colors.labelPrimary,
    textAlign = if (centered) TextAlign.Center else TextAlign.Start,
)

@Composable
internal fun Under(
    text: String,
    centered: Boolean = true,
) = Text(
    text,
    Modifier.fillMaxWidth().padding(top = Space.sm),
    style = MaterialTheme.typography.bodyMedium,
    color = Cp.colors.labelTertiary,
    textAlign = if (centered) TextAlign.Center else TextAlign.Start,
)

@Composable
internal fun Warn(text: String) = Text(text, Modifier.fillMaxWidth().padding(vertical = Space.sm), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.warn)

/** No on the left and yes on the right, one under the other where the text is large. */
@Composable
internal fun YesNo(
    yes: String,
    no: String?,
    busy: Boolean,
    onAnswer: (Boolean) -> Unit,
) {
    if (LocalConfiguration.current.fontScale >= WIDE_TEXT || no == null) {
        Column(Modifier.fillMaxWidth().padding(top = Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            CpButton(yes, { onAnswer(true) }, Modifier.fillMaxWidth(), enabled = !busy, busy = busy)
            no?.let { CpButton(it, { onAnswer(false) }, Modifier.fillMaxWidth(), primary = false, enabled = !busy) }
        }
    } else {
        Row(Modifier.fillMaxWidth().padding(top = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            CpButton(no, { onAnswer(false) }, Modifier.weight(NO_SHARE), primary = false, enabled = !busy)
            CpButton(yes, { onAnswer(true) }, Modifier.weight(1f), enabled = !busy, busy = busy)
        }
    }
}

private const val NO_SHARE = 0.72f

/** What an agent asks, whole: nobody says yes to something they could not read. */
@Composable
internal fun PcAskBody(
    ask: PcAsk,
    work: PcWork,
    sending: Boolean,
    acts: PcActs,
) = Column(Modifier.fillMaxWidth()) {
    if (ask.note.isNotBlank()) Text(ask.note, Modifier.padding(top = Space.xs), style = MaterialTheme.typography.bodyLarge, color = Cp.colors.labelSecondary)
    if (ask.code.isNotBlank()) {
        val card = ask.kind == "card"
        SelectionContainer(Modifier.fillMaxWidth().padding(top = Space.md).then(if (card) Modifier.background(Cp.colors.bgModule, Radius.md).padding(Space.md) else Modifier)) {
            Text(
                ask.code,
                style = if (card) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
                fontFamily = if (card) FontFamily.Monospace else null,
                color = Cp.colors.labelPrimary,
            )
        }
    }
    // A second tap meant for the question before must not answer this one, which has just taken its place.
    val fresh = remember(ask.id) { SystemClock.uptimeMillis() }
    when (ask.kind) {
        "quest" -> Questions(ask, sending, acts)
        "card", "plan" ->
            YesNo(ask.yes, stringResource(if (ask.kind == "plan") R.string.pc_drop else R.string.pc_no), sending) {
                if (SystemClock.uptimeMillis() - fresh > FRESH_MS) acts.answer(ask, it, work.id)
            }
    }
}

private const val FRESH_MS = 700L

@Composable
private fun Questions(
    ask: PcAsk,
    sending: Boolean,
    acts: PcActs,
) {
    var picked by rememberSaveable(ask.id) { mutableStateOf(List(ask.asks.size) { emptyList<String>() }) }
    var own by rememberSaveable(ask.id) { mutableStateOf(List(ask.asks.size) { "" }) }
    ask.asks.forEachIndexed { n, q ->
        Text(q.question, Modifier.padding(top = Space.lg, bottom = Space.xs), style = MaterialTheme.typography.titleMedium, color = Cp.colors.labelPrimary)
        q.options.forEach { o ->
            val on = o in picked[n]
            AskChoice(o, null, on, last = o == q.options.last()) {
                val next =
                    if (on) {
                        picked[n] - o
                    } else if (q.many) {
                        picked[n] + o
                    } else {
                        listOf(o)
                    }
                picked = picked.mapIndexed { i, was -> if (i == n) next else was }
            }
        }
        OutlinedTextField(
            own[n],
            { s -> own = own.mapIndexed { i, was -> if (i == n) s else was } },
            Modifier.fillMaxWidth().padding(top = Space.sm),
            placeholder = { Text(stringResource(R.string.pc_own)) },
            shape = Radius.md,
        )
    }
    YesNo(stringResource(R.string.pc_send), null, sending) { acts.tell(ask, picked.mapIndexed { i, p -> PcAnswer(p, own[i].trim()) }) }
    Under(stringResource(R.string.pc_send_note))
}

/** One job: who does it, what they are at this moment, for how long and how far. */
@Composable
internal fun PcJobRow(
    work: PcWork,
    now: Long,
    onClick: () -> Unit,
) {
    val lane = work.lanes.firstOrNull { it.busy } ?: work.lanes.firstOrNull()
    val on = lane?.busy == true
    val quiet = work.state == "done" || work.state == "open"
    Row(
        Modifier.fillMaxWidth().clip(Radius.md).clickable(role = Role.Button, onClick = onClick).heightIn(min = 72.dp).padding(vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.lg),
    ) {
        GuestFace(
            lane?.look.orEmpty(),
            46.dp,
            when {
                work.asks.isNotEmpty() -> Mood.ASKING
                on -> Mood.AWAKE
                else -> Mood.ASLEEP
            },
        )
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.Bottom) {
                Text(
                    work.title,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (quiet) Cp.colors.labelSecondary else Cp.colors.labelPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    when {
                        on -> lasted(lane.ms)
                        now > 0 && work.at > 0 -> ago(work.at, now, ZoneId.systemDefault()).label()
                        else -> ""
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = Cp.colors.labelTertiary,
                )
            }
            Text(
                when {
                    work.asks.isNotEmpty() -> stringResource(R.string.pc_state_asks)
                    on -> lane.stand
                    work.state == "open" -> stringResource(R.string.pc_state_open)
                    else -> work.folder.ifBlank { stringResource(R.string.pc_state_done) }
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (work.asks.isNotEmpty()) Cp.colors.accentText else Cp.colors.labelTertiary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!quiet && work.steps > 0) StepBar(work.made, work.steps, Modifier.padding(top = Space.sm))
        }
    }
}

private const val STEPS_DRAWN = 12

/** The plan as a strip: what is behind it is lit, the step it is at half so. */
@Composable
internal fun StepBar(
    made: Int,
    steps: Int,
    modifier: Modifier = Modifier,
) {
    val c = Cp.colors
    val words = stringResource(R.string.pc_steps, made, steps)
    val said = modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = words }
    if (steps > STEPS_DRAWN) {
        LinearProgressIndicator({ made / steps.toFloat() }, said.height(4.dp), color = c.accent, trackColor = c.border, drawStopIndicator = {})
        return
    }
    Row(said, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
        repeat(steps) { i ->
            Box(Modifier.weight(1f).height(4.dp).clip(CircleShape).background(if (i < made) c.accent else c.border)) {
                if (i == made) Box(Modifier.fillMaxWidth(HALF).fillMaxHeight().background(c.accent))
            }
        }
    }
}

private const val HALF = 0.45f

@Composable
internal fun lasted(ms: Long): String {
    val minutes = (ms / MINUTE).toInt()
    return when {
        minutes < 1 -> stringResource(R.string.pc_just_began)
        minutes < HOUR -> stringResource(R.string.ago_minutes, minutes)
        else -> stringResource(R.string.pc_hours, minutes / HOUR, minutes % HOUR)
    }
}

/** An app an agent wants to see on this phone. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PcTrialBody(
    trial: PcTrial,
    now: TrialNow?,
    acts: PcActs,
) = Column(Modifier.fillMaxWidth()) {
    val busy = now?.step in setOf(TrialStep.ACCESS, TrialStep.FETCH, TrialStep.ASK, TrialStep.INSTALL, TrialStep.LOOK)
    if (trial.about.isNotBlank()) Text(trial.about, Modifier.padding(top = Space.md), style = MaterialTheme.typography.bodyLarge, color = Cp.colors.labelSecondary)
    Under(stringResource(R.string.pc_trial_text))
    if (now != null) {
        FlowRow(Modifier.fillMaxWidth().padding(top = Space.md)) { Text(trialWords(now), style = MaterialTheme.typography.bodyLarge, color = if (busy) Cp.colors.labelPrimary else Cp.colors.warn) }
    }
    if (now?.step == TrialStep.FETCH) {
        LinearProgressIndicator(
            { now.percent / PERCENT },
            Modifier.fillMaxWidth().padding(top = Space.sm).height(4.dp),
            color = Cp.colors.accent,
            trackColor = Cp.colors.border,
            drawStopIndicator = {},
        )
    }
    YesNo(stringResource(R.string.pc_trial_yes), stringResource(R.string.pc_trial_no).takeIf { !trial.mine && !busy }, busy) { acts.trial(trial, it) }
}

private const val PERCENT = 100f

@Composable
internal fun trialWords(now: TrialNow): String =
    when (now.step) {
        TrialStep.FETCH -> stringResource(R.string.pc_trial_fetch, now.percent)
        TrialStep.ACCESS -> stringResource(R.string.pc_trial_access)
        TrialStep.ASK -> stringResource(R.string.pc_trial_ask)
        TrialStep.INSTALL -> stringResource(R.string.pc_trial_install)
        TrialStep.LOOK -> stringResource(R.string.pc_trial_look)
        TrialStep.WELL -> stringResource(R.string.pc_trial_well)
        TrialStep.FELL -> stringResource(R.string.pc_trial_fell)
        TrialStep.NO_LINE -> stringResource(R.string.pc_trial_no_line)
        TrialStep.NO_SHELL -> stringResource(R.string.pc_trial_no_shell)
        TrialStep.REFUSED -> stringResource(R.string.pc_trial_refused)
        TrialStep.GONE -> stringResource(R.string.pc_trial_gone)
        TrialStep.OURS -> stringResource(R.string.pc_trial_ours)
    }

/** How the last order went; one that arrived needs no words, the page shows it. */
@Composable
internal fun PcWordLine(word: PcWord) =
    when (word) {
        PcWord.DONE -> Unit
        PcWord.GONE -> Warn(stringResource(R.string.pc_word_gone))
        PcWord.CHANGED -> Warn(stringResource(R.string.pc_word_changed))
        PcWord.BUSY -> Warn(stringResource(R.string.pc_word_busy))
        PcWord.UNSURE -> Warn(stringResource(R.string.pc_word_unsure))
    }

/** The bar at the foot of the page that begins a job. */
@Composable
internal fun NewJobBar(onClick: () -> Unit) =
    Row(
        Modifier.fillMaxWidth().padding(
            horizontal = Space.page,
            vertical = Space.md,
        ).clip(CircleShape).background(Cp.colors.bgLayer1).clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(start = Space.xl, end = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.pc_new_job), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = Cp.colors.labelSecondary)
        Box(Modifier.size(Space.touch).background(Cp.colors.accentSoft, CircleShape), contentAlignment = Alignment.Center) { Icon(CpIcons.Plus, null, tint = Cp.colors.accentText) }
    }

/** A word to the open job. */
@Composable
internal fun SayBar(
    key: Long,
    sending: Boolean,
    onSay: (String) -> Unit,
) {
    var text by rememberSaveable(key) { mutableStateOf("") }
    val ready = text.isNotBlank() && !sending
    TextField(
        text,
        { text = it },
        Modifier.fillMaxWidth().padding(horizontal = Space.page, vertical = Space.md),
        placeholder = { Text(stringResource(R.string.pc_say_hint)) },
        maxLines = 5,
        shape = Radius.xl,
        colors =
            TextFieldDefaults.colors(
                focusedContainerColor = Cp.colors.bgLayer1,
                unfocusedContainerColor = Cp.colors.bgLayer1,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
        trailingIcon = {
            CpIconButton(CpIcons.ArrowUp, stringResource(R.string.pc_say), {
                onSay(text.trim())
                text = ""
            }, enabled = ready, tint = if (ready) Cp.colors.onAccent else Cp.colors.labelTertiary, container = if (ready) Cp.colors.accent else Color.Transparent)
        },
    )
}
