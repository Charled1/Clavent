package dev.clavent.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.ApprovalCountdown
import dev.clavent.policy.ApprovalHabits
import dev.clavent.ui.chat.WorkGo
import dev.clavent.ui.futures.ConfirmGate
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.SentenceWord
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.WordChoices
import dev.clavent.ui.theme.WordSentence
import dev.clavent.ui.theme.panelFill
import dev.clavent.ui.theme.panelLine
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val TICK_MS = 500L
private const val SECOND_MS = 1000L
private const val RAW_MAX = 800
private const val NAME_EMS = 4.8f
private const val VALUE_LINES = 6

/** From this text size on, the two answers stand one under the other. */
private const val WIDE_TEXT = 1.3f

/**
 * The approval (maketler-8): one question, the text the other side will see exactly as it goes out, who it goes to and
 * what follows, and how long it waits. Money and lock are answered with the fingerprint. Presentation only: every answer
 * goes through [ApprovalCenter.resolve].
 */
@Composable
internal fun ApprovalSheet(
    p: ApprovalCenter.Pending,
    approvals: ApprovalCenter,
) {
    val card = approvalPresentation(p)
    val words = remember(p.id) { approvalWords(p) }
    val sends = words.outgoing != null
    var next by remember(p.id) { mutableStateOf(NextTime()) }
    ApprovalPanel {
        ApprovalBody(p, words)
        Answers(p, approvals, card, sends) { next }
        if (p.yesesBefore >= ApprovalHabits.HABIT && nextTimes(card).size > 1) {
            Text(stringResource(R.string.approval_habit, p.yesesBefore), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelPrimary)
        }
        NextTimeSentence(nextTimes(card), next) { next = it }
    }
}

/** What is asked, in the same words wherever the question stands: the question, what goes out, the facts and the time left. */
@Composable
internal fun ApprovalBody(
    p: ApprovalCenter.Pending,
    words: ApprovalWords,
) {
    val sends = words.outgoing != null
    Text(
        words.title ?: words.arg?.let { stringResource(words.ask, it) } ?: stringResource(words.ask),
        Modifier.semantics { heading() },
        style = MaterialTheme.typography.titleLarge,
        color = Cp.colors.labelPrimary,
    )
    words.outgoing?.let { Outgoing(it) }
    words.about?.let { About(it) }
    ApprovalFacts(approvalFacts(p, words, sends), words.given)
    words.raw?.let { Raw(it) }
    if (!p.patient) TimeLeft(p, sends)
}

/** The panel every approval stands on. */
@Composable
internal fun ApprovalPanel(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Space.sm, vertical = Space.xs).clip(Radius.panel)
            .panelFill().panelLine(Radius.panel).padding(horizontal = Space.page, vertical = Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.md),
    ) { content() }
}

/** The message as the other side will read it. */
@Composable
private fun Outgoing(text: String) {
    val shape = Radius.bubbleUser
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Text(
            text,
            Modifier.widthIn(max = 300.dp).clip(shape).background(Cp.colors.accent).heightIn(max = 200.dp).verticalScroll(rememberScrollState())
                .padding(horizontal = Space.lg, vertical = Space.md).testTag("approval-outgoing"),
            style = MaterialTheme.typography.bodyLarge,
            color = Cp.colors.onAccent,
        )
    }
}

@Composable
private fun About(text: String) {
    Text(
        text,
        Modifier.fillMaxWidth().heightIn(max = 200.dp).verticalScroll(rememberScrollState()),
        style = MaterialTheme.typography.bodyLarge,
        color = Cp.colors.labelSecondary,
    )
}

@Composable
private fun approvalFacts(
    p: ApprovalCenter.Pending,
    words: ApprovalWords,
    sends: Boolean,
): List<ApprovalField> {
    val app = p.scope?.let { it.pkgLabel ?: it.pkg }
    val kind = ApprovalLook.kind(p.tool)
    return approvalFields(
        // The question already names the app it sends with.
        app = app.takeUnless { words.title == null && words.arg == it },
        recipient = p.scope?.target?.let { approvalRecipientText(it.label, it.masked) },
        effect = approvalEffect(kind)?.takeIf { kind != ApprovalKind.MESSAGE || sends }?.let { stringResource(it) },
    )
}

/** Names on the left, what they are on the right. */
@Composable
internal fun ApprovalFacts(
    fields: List<ApprovalField>,
    given: List<Pair<String, String>> = emptyList(),
) {
    if (fields.isEmpty() && given.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        given.forEach { (key, value) -> Fact(givenLabel(key)?.let { stringResource(it) } ?: key.replace('_', ' '), value) }
        fields.forEach { Fact(stringResource(it.label), it.value) }
    }
}

@Composable
private fun Fact(
    label: String,
    value: String,
) {
    val style = MaterialTheme.typography.bodyMedium
    // The column grows with the reader's letters, so a name is not cut in two.
    val names = with(LocalDensity.current) { (style.fontSize * NAME_EMS).toDp() }
    Row(horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        Text(label, Modifier.width(names), style = style, color = Cp.colors.labelTertiary)
        Text(value, Modifier.weight(1f), style = style, color = Cp.colors.labelPrimary, maxLines = VALUE_LINES, overflow = TextOverflow.Ellipsis)
    }
}

/** The request as it came, for the one who wants to see it. */
@Composable
private fun Raw(text: String) {
    var open by remember { mutableStateOf(false) }
    Column {
        WorkGo(stringResource(if (open) R.string.approval_details_hide else R.string.approval_details), "approval-raw") { open = !open }
        if (open) {
            Text(
                text.take(RAW_MAX),
                Modifier.fillMaxWidth().heightIn(max = 180.dp).clip(Radius.md).background(Cp.colors.bgBase)
                    .verticalScroll(rememberScrollState()).padding(Space.md),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = Cp.colors.labelSecondary,
            )
        }
    }
}

@Composable
private fun TimeLeft(
    p: ApprovalCenter.Pending,
    sends: Boolean,
) {
    val c = Cp.colors
    var now by remember(p.id) { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(p.id) {
        while (true) {
            now = System.currentTimeMillis()
            delay(TICK_MS)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(c.border)) {
            Box(Modifier.fillMaxWidth(ApprovalCountdown.remainingFraction(p.startedAt, now).coerceIn(0f, 1f)).height(3.dp).clip(CircleShape).background(c.warn))
        }
        val left = (ApprovalCountdown.remainingMs(p.startedAt, now) / SECOND_MS).toInt()
        Text(
            pluralStringResource(if (sends) R.plurals.ask_left_send else R.plurals.ask_left, left, left),
            style = MaterialTheme.typography.bodySmall,
            color = c.labelTertiary,
        )
    }
}

@Composable
private fun Answers(
    p: ApprovalCenter.Pending,
    approvals: ApprovalCenter,
    card: ApprovalPresentation,
    sends: Boolean,
    next: () -> NextTime,
) {
    val ctx = LocalContext.current
    val activity = remember(ctx) { ctx.findActivity() as? ComponentActivity }
    val scope = rememberCoroutineScope()
    val tick = LocalHapticFeedback.current
    var checking by remember { mutableStateOf(false) }
    val fingerprintTitle = stringResource(R.string.approval_fingerprint_title)
    val chat = (ctx.applicationContext as? ClaventApp)?.chat
    val edit = LocalApprovalEdit.current
    Column {
        AnswerButtons(
            card.biometric,
            sends,
            enabled = !card.biometric || (activity != null && !checking),
            onNo = { approvals.resolve(p.id, false) },
        ) {
            if (card.biometric) {
                // Money and lock: the fingerprint (the phone's own PIN as fallback) is the yes; no is always there.
                val host = activity ?: return@AnswerButtons
                if (checking) return@AnswerButtons
                checking = true
                scope.launch {
                    val ok = ConfirmGate.confirm(host, fingerprintTitle, p.title)
                    checking = false
                    if (ok) {
                        tick.performHapticFeedback(HapticFeedbackType.LongPress)
                        approvals.resolve(p.id, true, verified = true)
                    }
                }
            } else {
                tick.performHapticFeedback(HapticFeedbackType.LongPress)
                next().let { approvals.resolve(p.id, true, it.quiet, grantSpan = it.span) }
            }
        }
        if (edit != null && p.session != null && p.session == chat?.currentSession()) {
            WorkGo(stringResource(R.string.thread_edit), "approval-edit") {
                if (!checking && !p.answer.isCompleted && p.session == chat?.currentSession()) {
                    approvals.resolve(p.id, false)
                    edit()
                }
            }
        }
    }
}

/** The two answers, named by what they do. */
@Composable
internal fun AnswerButtons(
    finger: Boolean,
    sends: Boolean,
    enabled: Boolean,
    onNo: () -> Unit,
    onYes: () -> Unit,
) = AnswerPair(
    no = { m ->
        val label =
            if (finger) {
                R.string.ask_give_up
            } else if (sends) {
                R.string.ask_no_send
            } else {
                R.string.ask_no
            }
        CpButton(stringResource(label), onNo, m.testTag("approval-no"), primary = false)
    },
) { m ->
    val label =
        if (finger) {
            R.string.approval_fingerprint
        } else if (sends) {
            R.string.ask_yes_send
        } else {
            R.string.ask_yes
        }
    CpButton(stringResource(label), onYes, m.testTag("approval-yes"), enabled = enabled)
}

private const val YES_WEIGHT = 1.4f

@Composable
private fun AnswerPair(
    no: @Composable (Modifier) -> Unit,
    yes: @Composable (Modifier) -> Unit,
) {
    if (LocalConfiguration.current.fontScale >= WIDE_TEXT) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            yes(Modifier.fillMaxWidth())
            no(Modifier.fillMaxWidth())
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            no(Modifier.weight(1f))
            yes(Modifier.weight(YES_WEIGHT))
        }
    }
}

/** "Bundan sonra [yine sor]." The word opens the other ways, and only a yes makes the chosen one real. */
@Composable
internal fun NextTimeSentence(
    choices: List<NextTime>,
    chosen: NextTime,
    onPick: (NextTime) -> Unit,
) {
    if (choices.isEmpty()) return
    val c = Cp.colors
    var open by remember { mutableStateOf(false) }
    Column {
        WordSentence(
            stringResource(R.string.ask_next),
            listOf(SentenceWord(stringResource(nextTimeRes(chosen))) { open = !open }),
            MaterialTheme.typography.bodyMedium,
            Modifier.clickable(role = Role.Button) { open = !open }.padding(vertical = Space.md).testTag("approval-next"),
            color = c.labelTertiary,
        )
        if (open) {
            WordChoices(choices.map { stringResource(nextTimeRes(it)) }, choices.indexOf(chosen)) {
                onPick(choices[it])
                open = false
            }
        }
    }
}
