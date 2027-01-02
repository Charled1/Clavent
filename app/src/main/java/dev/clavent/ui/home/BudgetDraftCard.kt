package dev.clavent.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.BudgetDraft
import dev.clavent.budget.BudgetDrafts
import dev.clavent.budget.DraftDone
import dev.clavent.budget.DraftState
import dev.clavent.budget.ui.MainMoneyLabels
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/** The plan the answer drafted, as it stands now: an old reply shows it applied or undone. */
@Composable
internal fun BudgetDraftCard(
    app: ClaventApp,
    id: Int,
    /** Null while the agent is busy. */
    onSend: ((String) -> Unit)?,
) {
    val drafts by app.budgetDrafts.state.collectAsState()
    val draft = drafts.firstOrNull { it.id == id } ?: return
    val hidden by app.mainMoneyPrefs.hideAmounts.collectAsState()
    val scope = rememberCoroutineScope()
    var said by remember { mutableStateOf<DraftDone?>(null) }

    fun run(what: (Int) -> DraftDone) {
        scope.launch { said = withContext(Dispatchers.IO) { runCatching { what(id) }.getOrDefault(DraftDone.FAILED) } }
    }
    val edit = stringResource(R.string.draft_edit_ask)
    BudgetDraftView(
        draft,
        old = app.budgetDrafts.old(draft),
        hidden = hidden,
        failed = said == DraftDone.FAILED,
        onApply = { run(app.budgetDrafts::apply) },
        onUndo = { run(app.budgetDrafts::undo) },
        onEdit = onSend?.let { send -> { send(edit) } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BudgetDraftView(
    draft: BudgetDraft,
    old: Boolean,
    hidden: Boolean,
    failed: Boolean,
    onApply: () -> Unit,
    onUndo: () -> Unit,
    onEdit: (() -> Unit)?,
    open: Boolean = false,
) {
    val c = Cp.colors
    val locale = LocalContext.current.resources.configuration.locales[0]
    var shown by rememberSaveable(draft.id) { mutableStateOf(open) }

    fun money(v: Long) = MainMoneyLabels.withUnit(v, hidden)
    Column(
        Modifier.fillMaxWidth().padding(vertical = Space.sm).clip(Radius.lg).background(c.bgLayer2).padding(Space.lg).testTag("budget-draft"),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        val month = YearMonth.parse(draft.month).format(DateTimeFormatter.ofPattern("LLLL", locale))
        Text(stringResource(R.string.draft_title, month), style = MaterialTheme.typography.titleMedium, color = c.labelPrimary)
        Text(
            when {
                failed -> stringResource(R.string.draft_failed)
                draft.state == DraftState.APPLIED -> stringResource(R.string.draft_applied)
                old -> stringResource(R.string.draft_old)
                draft.state == DraftState.UNDONE -> stringResource(R.string.draft_undone)
                else -> draft.why.ifBlank { stringResource(R.string.draft_open) }
            },
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyLarge,
            color = if (failed) c.warn else c.labelPrimary,
        )
        draft.limits.forEach { row ->
            HorizontalDivider(color = c.border)
            val next = row.now?.let { stringResource(R.string.draft_limit, money(it)) } ?: stringResource(R.string.draft_no_limit)
            Figure(row.category, next, if (row.category in draft.kept) stringResource(R.string.draft_kept) else null)
        }
        draft.saving?.let {
            HorizontalDivider(color = c.border)
            Figure(stringResource(R.string.draft_saving), money(it), if (draft.savingKept) stringResource(R.string.draft_kept) else null)
        }
        if (shown) Ground(draft, ::money)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.lg)) {
            val plain = Modifier
            MoneyGo(stringResource(if (shown) R.string.draft_hide else R.string.draft_show), plain) { shown = !shown }
            if (draft.state == DraftState.APPLIED) {
                MoneyGo(stringResource(R.string.draft_undo), plain, onClick = onUndo)
            } else if (!old) {
                MoneyGo(stringResource(R.string.draft_apply), plain, onClick = onApply)
            }
            if (onEdit != null) MoneyGo(stringResource(R.string.draft_edit), plain, onClick = onEdit)
        }
    }
}

@Composable
private fun Figure(
    what: String,
    figure: String,
    note: String?,
) {
    val c = Cp.colors
    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.md)) {
            Text(what, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
            Text(figure, style = MaterialTheme.typography.titleSmall, color = c.labelPrimary)
        }
        note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.labelTertiary) }
    }
}

/** What it stands on and what it cannot know, both from the records and not from the model. */
@Composable
private fun Ground(
    draft: BudgetDraft,
    money: (Long) -> String,
) {
    val c = Cp.colors
    val b = draft.basis
    val lines =
        buildList {
            if (b.months == 0) {
                add(stringResource(R.string.draft_ground_none))
            } else {
                add(pluralStringResource(R.plurals.draft_ground, b.months, b.months, b.records, money(b.spending)))
                draft.limits.forEach {
                    val was = it.was
                    add(if (was == null) stringResource(R.string.draft_usual_free, it.category, money(it.usual)) else stringResource(R.string.draft_usual, it.category, money(it.usual), money(was)))
                }
                if (b.incomeHigh > b.incomeLow) add(stringResource(R.string.draft_income, money(b.incomeLow), money(b.incomeHigh)))
                if (b.months < BudgetDrafts.MONTHS) add(stringResource(R.string.draft_few))
            }
            if (b.waiting > 0) add(pluralStringResource(R.plurals.draft_waiting, b.waiting, b.waiting))
            add(stringResource(R.string.draft_only))
        }
    HorizontalDivider(color = c.border)
    lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary) }
}
