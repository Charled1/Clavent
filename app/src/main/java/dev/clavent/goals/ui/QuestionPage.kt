package dev.clavent.goals.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyPage
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.goals.Goal
import dev.clavent.goals.Goals
import dev.clavent.goals.Question
import dev.clavent.goals.QuestionOption
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.hairline
import java.time.Instant
import java.time.ZoneId

/** One question with its answers; one tap is enough. What happens without an answer stands under it. */
@Composable
internal fun QuestionPage(
    goal: Goal,
    q: Question,
    ui: GoalsUi,
    back: () -> Unit,
    onAnswer: (QuestionOption?, String) -> Unit,
) {
    var writing by rememberSaveable(q.id) { mutableStateOf(false) }
    var text by rememberSaveable(q.id) { mutableStateOf("") }
    MoneyPage(goal.title, back) {
        MoneyHeadline(q.text)
        MoneyText(q.why)
        Column(Modifier.padding(top = Space.lg)) {
            for (o in q.options) Answer(o) { onAnswer(o, o.text) }
        }
        if (writing) {
            OutlinedTextField(text, { text = it.take(Goals.MAX_REPLY) }, Modifier.fillMaxWidth().padding(top = Space.sm), placeholder = { Text(stringResource(R.string.goals_ask_other_hint)) })
            CpButton(stringResource(R.string.goals_ask_send), { onAnswer(null, text) }, Modifier.padding(top = Space.md), enabled = text.isNotBlank())
        } else {
            MoneyGo(stringResource(R.string.goals_ask_other), Modifier) { writing = true }
        }
        MoneySection(stringResource(R.string.goals_ask_silent)) {
            MoneyText(q.ifSilent)
            val again = Instant.ofEpochMilli(q.notifiedAt ?: q.askedAt).atZone(ZoneId.systemDefault()).toLocalDate().plusDays(Goals.REMIND_DAYS)
            val later = if (q.remindedAt == null && again >= ui.today) stringResource(R.string.goals_ask_again, ui.words.look.day(again)) else stringResource(R.string.goals_ask_waits)
            MoneyText(later, Modifier.padding(top = Space.xs))
        }
    }
}

@Composable
private fun Answer(
    option: QuestionOption,
    onPick: () -> Unit,
) {
    val c = Cp.colors
    Column(
        Modifier.fillMaxWidth().padding(vertical = Space.xs).clip(Radius.lg).background(c.bgLayer2).hairline(Radius.lg, c.border)
            .clickable(role = Role.Button, onClick = onPick).heightIn(min = Space.touch).padding(Space.lg),
    ) {
        Text(option.text, style = MaterialTheme.typography.titleMedium, color = c.labelPrimary)
        if (option.detail.isNotEmpty()) Text(option.detail, style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
        // The tap sends this in the user's name, so it is on the screen word for word before the tap.
        option.request?.let {
            Text(stringResource(R.string.goals_ask_sends, it), Modifier.padding(top = Space.xs), style = MaterialTheme.typography.bodyMedium, color = c.accentText)
        }
    }
}
