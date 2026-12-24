package dev.clavent.goals.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyLook
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.goals.Goal
import dev.clavent.goals.GoalState
import dev.clavent.goals.Plan
import dev.clavent.goals.PlanWish
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import java.time.LocalDate

/** The cards the agent drafted in this chat. They stand at its end until the user starts or drops them. */
@Composable
internal fun ChatPlans(
    app: ClaventApp,
    drafts: List<Goal>,
    onEdit: (String) -> Unit,
) {
    val hidden by app.mainMoneyPrefs.hideAmounts.collectAsState()
    val failed by app.goals.failed.collectAsState()
    val res = LocalContext.current.resources
    val today = LocalDate.now()
    val words = remember(hidden, today, res) { GoalWords(res, MoneyLook(hidden), today) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.md)) {
        for (g in drafts) PlanCard(g, words, today, failed == g.id, { app.goals.start(g) }, { onEdit(res.getString(R.string.goals_card_edit, g.title)) }, { app.goals.discard(g.id) })
    }
}

/** Drafts that belong to the chat on the screen. */
internal fun draftsOf(
    goals: List<Goal>,
    session: String?,
): List<Goal> = goals.filter { it.state == GoalState.DRAFT && session != null && it.chat == session }

/** What the agent wants to carry, and what it may do on the way. The limits are written by the phone, not by the model. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlanCard(
    goal: Goal,
    words: GoalWords,
    today: LocalDate,
    failed: Boolean,
    onStart: () -> Unit,
    onChange: () -> Unit,
    onDrop: () -> Unit,
) {
    Panel {
        Title(goal.title)
        PlanLine(goal.plan.steps, goal.due, today, words)
        Named(stringResource(R.string.goals_card_measure), words.meter(goal.meter))
        words.onStart(goal)?.let { Named(stringResource(R.string.goals_card_on_start), it) }
        PlanRows(goal.plan, words)
        if (failed) Text(stringResource(R.string.goals_card_failed), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.warn)
        FlowRow(Modifier.padding(top = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            CpButton(stringResource(R.string.goals_card_start), onStart)
            CpButton(stringResource(R.string.goals_card_change), onChange, primary = false)
            CpButton(stringResource(R.string.goals_card_drop), onDrop, primary = false)
        }
        MoneyNote(stringResource(R.string.goals_card_note))
    }
}

/** A changed plan next to the reason for it; the old one stays in force until the user agrees. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WishCard(
    wish: PlanWish,
    words: GoalWords,
    today: LocalDate,
    onAnswer: (Boolean) -> Unit,
) {
    Panel {
        Title(stringResource(R.string.goals_wish_title))
        Text(wish.why, style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary)
        PlanLine(wish.plan.steps, wish.due, today, words)
        wish.due?.let { Named(stringResource(R.string.goals_wish_due), words.look.day(it)) }
        PlanRows(wish.plan, words)
        FlowRow(Modifier.padding(top = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            CpButton(stringResource(R.string.goals_wish_yes), { onAnswer(true) })
            CpButton(stringResource(R.string.goals_wish_no), { onAnswer(false) }, primary = false)
        }
    }
}

@Composable
private fun PlanRows(
    plan: Plan,
    words: GoalWords,
) {
    Named(stringResource(R.string.goals_card_steps), plan.steps.joinToString("\n") { words.step(it) })
    Named(stringResource(R.string.goals_card_free), words.free(plan.free))
    Named(stringResource(R.string.goals_card_asks), listOf(plan.asks.trim(), stringResource(R.string.goals_card_asks_always)).filter { it.isNotEmpty() }.joinToString("\n"))
    Named(stringResource(R.string.goals_card_never), stringResource(R.string.goals_card_never_text))
    Named(stringResource(R.string.goals_card_often), words.often(plan))
}

@Composable
private fun Panel(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = Space.sm).clip(Radius.lg).background(Cp.colors.bgLayer2).padding(Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) { content() }
}

@Composable
private fun Title(text: String) {
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, color = Cp.colors.labelPrimary)
}

/** The name stands over its text, so a large font never squeezes the text into a column. */
@Composable
private fun Named(
    name: String,
    text: String,
) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(name, style = MaterialTheme.typography.labelMedium, color = Cp.colors.labelTertiary)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelPrimary)
    }
}
