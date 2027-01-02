package dev.clavent.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.chat.ChatSession
import dev.clavent.chat.PlanPrompt
import dev.clavent.chat.QuestionCenter
import dev.clavent.engine.UserQuestion
import dev.clavent.ui.MarkdownText
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpChip
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.hairline

/** The agent's ask_user_question: options to tap, optional typed answer, Send or Skip. */
@Composable
fun PendingQuestions(center: QuestionCenter) {
    val pending by center.pending.collectAsState()
    pending.forEach { p ->
        val req = p.request
        // Per question: chosen labels and typed text, kept while the card is on screen.
        val chosen = remember(req.requestId) { mutableStateMapOf<String, Set<String>>() }
        val typed = remember(req.requestId) { mutableStateMapOf<String, String>() }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = Space.sm, vertical = Space.xs).clip(Radius.lg).background(Cp.colors.accentSoft)
                .hairline(Radius.lg, Cp.colors.accent.copy(alpha = 0.35f)).padding(Space.md)
                .heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            // E13: a plan review shows the plan itself and two plain choices.
            req.questions.singleOrNull()?.takeIf { it.kind == PlanPrompt.REVIEW_KIND }?.let { q ->
                PlanReview(q, typed[q.id].orEmpty(), { typed[q.id] = it }) { approve, edited ->
                    center.answer(req.requestId, listOf(PlanPrompt.review(q, approve, typed[q.id].orEmpty(), edited)))
                }
                return@Column
            }
            req.questions.forEach { q ->
                q.header?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = Cp.colors.accent) }
                Text(q.question, style = MaterialTheme.typography.titleSmall, color = Cp.colors.labelPrimary)
                if (q.options.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        q.options.forEach { o ->
                            val on = o.label in chosen[q.id].orEmpty()
                            CpChip(o.label, onClick = {
                                val now = chosen[q.id].orEmpty()
                                chosen[q.id] =
                                    when {
                                        on -> now - o.label
                                        q.multiSelect -> now + o.label
                                        else -> setOf(o.label)
                                    }
                            }, active = on)
                        }
                    }
                    q.options.filter { it.label in chosen[q.id].orEmpty() }.mapNotNull { it.description }.forEach {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
                    }
                }
                OutlinedTextField(
                    typed[q.id].orEmpty(),
                    { typed[q.id] = it },
                    Modifier.fillMaxWidth(),
                    placeholder = { Text(stringResource(R.string.question_custom_hint)) },
                    maxLines = 3,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                CpButton(stringResource(R.string.question_send), {
                    center.answer(req.requestId, req.questions.map { QuestionCenter.answerFor(it, chosen[it.id].orEmpty(), typed[it.id].orEmpty()) })
                }, Modifier.weight(1f))
                CpButton(stringResource(R.string.question_skip), { center.skip(req.requestId) }, Modifier.weight(1f), primary = false)
            }
        }
    }
}

/** E13: the plan under review (markdown), a note for the model, approve or keep planning. */
@Composable
private fun PlanReview(
    q: UserQuestion,
    note: String,
    onNote: (String) -> Unit,
    onAnswer: (Boolean, String) -> Unit,
) {
    q.header?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = Cp.colors.accent) }
    var plan by rememberSaveable(q.detail) { mutableStateOf(q.detail.orEmpty()) }
    var editing by rememberSaveable(q.detail) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.plan_review_title), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = Cp.colors.labelPrimary)
        TextButton(onClick = { editing = !editing }) { Text(stringResource(if (editing) R.string.plan_review_edited else R.string.plan_review_edit)) }
    }
    if (editing) OutlinedTextField(plan, { plan = it }, Modifier.fillMaxWidth()) else MarkdownText(plan)
    OutlinedTextField(
        note,
        onNote,
        Modifier.fillMaxWidth(),
        placeholder = { Text(stringResource(R.string.question_custom_hint)) },
        maxLines = 3,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        CpButton(stringResource(R.string.plan_review_approve), { onAnswer(true, plan) }, Modifier.weight(1f), enabled = plan.isNotBlank())
        CpButton(stringResource(R.string.plan_review_keep), { onAnswer(false, "") }, Modifier.weight(1f), primary = false)
    }
}

/** E13: while plan mode is on (or armed for the next message) a thin line says so, with Off. */
@Composable
fun PlanStrip(chat: ChatSession) {
    val planning by chat.planMode.collectAsState()
    val armed by chat.planArmed.collectAsState()
    if (!planning && !armed) return
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.plan_strip),
            Modifier.weight(1f),
            style = MaterialTheme.typography.labelMedium,
            color = Cp.colors.accentText,
        )
        TextButton(onClick = { chat.setPlan(false) }) { Text(stringResource(R.string.plan_strip_off)) }
    }
}

/** A message that reads like a bigger job: one tap plans it first. */
@Composable
fun PlanOffer(
    chat: ChatSession,
    draft: String,
) {
    val planning by chat.planMode.collectAsState()
    val armed by chat.planArmed.collectAsState()
    if (planning || armed || draft.length < PlanPrompt.BIG) return
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.plan_offer), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = Cp.colors.labelSecondary)
        TextButton(onClick = { chat.setPlan(true) }) { Text(stringResource(R.string.plan_offer_yes)) }
    }
}
