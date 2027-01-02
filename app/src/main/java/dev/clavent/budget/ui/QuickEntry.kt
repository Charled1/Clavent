package dev.clavent.budget.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import dev.clavent.R
import dev.clavent.assistant.SuggestionRules
import dev.clavent.budget.Entry
import dev.clavent.budget.EntrySource
import dev.clavent.budget.Kind
import dev.clavent.budget.Money
import dev.clavent.budget.db.CategoryRow
import dev.clavent.money.CycleOutlook
import dev.clavent.money.MoneyView
import dev.clavent.money.QuickWords
import dev.clavent.money.Trial
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.pageGround
import java.time.LocalDate

/** The record a hurried line stands for; its category is empty when nothing says where it belongs. */
internal fun quickEntry(
    text: String,
    entries: List<Entry>,
    categories: List<CategoryRow>,
    today: LocalDate,
): Entry? {
    val words = QuickWords.read(text) ?: return null
    val open = categories.filterNot { it.archived }
    val name = QuickWords.category(words.note, entries, open.map { it.name })
    val row = name?.let { n -> open.firstOrNull { SuggestionRules.fold(it.name) == SuggestionRules.fold(n) } }
    // A category the agent once wrote may have no row of its own; it is still where this belongs.
    return Entry(today, words.amount, row?.kind ?: Kind.VARIABLE, row?.name ?: name.orEmpty(), words.note, "", source = EntrySource.MANUAL)
}

/** "Öğle yemeği 280": typed, understood, and what it leaves of the day said before it is saved. */
@Composable
internal fun QuickEntry(
    view: MoneyView?,
    categories: List<CategoryRow>,
    today: LocalDate,
    look: MoneyLook,
    /** True: the category is known, save it as it is. False: open it to be finished. */
    onEntry: (Entry, ready: Boolean) -> Unit,
    onReceipt: () -> Unit,
    onVoice: () -> Unit,
    onManual: () -> Unit,
    typed: String = "",
) {
    val c = Cp.colors
    var text by rememberSaveable { mutableStateOf(typed) }
    val entry = remember(text, view, categories) { quickEntry(text, view?.entries.orEmpty(), categories, today) }

    fun save() {
        val e = entry ?: return
        onEntry(e, e.category.isNotEmpty())
        text = ""
    }
    Column(
        Modifier.fillMaxWidth().background(pageGround).padding(horizontal = Space.page, vertical = Space.sm).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        if (entry != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                Column(Modifier.weight(1f)) {
                    val place = if (entry.category.isEmpty()) stringResource(R.string.money_quick_pick) else categoryLabel(entry.category, categories)
                    Text(stringResource(R.string.money_quick_read, place, look.lira(entry.amount)), style = MaterialTheme.typography.bodyMedium, color = c.labelPrimary)
                    if (entry.kind == Kind.VARIABLE && view != null && view.pool.known) {
                        Text(leaves(view, entry.amount, look), style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
                    }
                }
                CpButton(stringResource(if (entry.category.isEmpty()) R.string.money_quick_choose else R.string.budget_save), ::save)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
            OutlinedTextField(
                text,
                { text = it.take(MAX) },
                Modifier.weight(1f),
                shape = Radius.lg,
                placeholder = { Text(stringResource(R.string.money_quick_hint), style = MaterialTheme.typography.bodyMedium) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { save() }),
            )
            CpIconButton(CpIcons.Receipt, stringResource(R.string.budget_capture_receipt), onReceipt)
            CpIconButton(CpIcons.Mic, stringResource(R.string.budget_capture_voice), onVoice)
            CpIconButton(CpIcons.Plus, stringResource(R.string.budget_add_manual), onManual)
        }
    }
}

private const val MAX = 80

@Composable
private fun leaves(
    view: MoneyView,
    amount: Long,
    look: MoneyLook,
): String {
    val now = remember(view) { view.quickLook(0) }
    val then = remember(view, amount) { view.quickLook(amount) }
    return when {
        then.missing > 0 -> stringResource(R.string.money_quick_missing, look.about(then.missing))
        then.daysLeft == 1 -> stringResource(R.string.money_quick_last, look.about(then.todayLeft))
        then.over > 0 ->
            pluralStringResource(R.plurals.money_if_over, then.daysLeft - 1, look.about(then.over), then.daysLeft - 1, look.about(now.perDay), look.about(then.perDay))
        else -> stringResource(R.string.money_if_today, look.about(then.todayLeft), look.about(then.perDay))
    }
}

/** The day and the days after it once [amount] is spent, without the four hundred runs: this is worked out at every keystroke. */
private fun MoneyView.quickLook(amount: Long): CycleOutlook = copy(entries = emptyList()).outlook(Trial(once = amount))

/** What happened in the bank's app, written down here: money in, money out, or what the fund says it holds. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun FundSheet(
    code: String,
    inFund: Long,
    look: MoneyLook,
    onMove: (Long) -> Unit,
    onSet: (Long) -> Unit,
    onUndo: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var text by rememberSaveable { mutableStateOf("") }
    val amount = Money.parse(text)?.takeIf { it > 0 }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().imePadding().padding(horizontal = Space.page).padding(bottom = Space.lg).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            Text(stringResource(R.string.money_fund_sheet, code, look.lira(inFund)), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.money_fund_sheet_text), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary)
            OutlinedTextField(
                text,
                { text = Money.quickInputFilter(it) },
                Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.budget_field_amount)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                CpButton(stringResource(R.string.money_fund_in), { amount?.let(onMove) }, enabled = amount != null)
                CpButton(stringResource(R.string.money_fund_out), { amount?.let { onMove(-it) } }, enabled = amount != null && inFund > 0)
                CpButton(stringResource(R.string.money_fund_is), { amount?.let(onSet) }, primary = false, enabled = amount != null)
                if (onUndo != null) CpButton(stringResource(R.string.money_fund_undo), onUndo, primary = false)
            }
        }
    }
}
