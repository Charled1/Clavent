package dev.clavent.budget.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import dev.clavent.R
import dev.clavent.budget.Money
import dev.clavent.budget.Recurring
import dev.clavent.budget.RecurringCatchUp
import dev.clavent.budget.db.CategoryRow
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpChip
import dev.clavent.ui.theme.CpSwitch
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.hairline
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

internal fun shortDate(d: LocalDate) = d.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))

/** G: recurring records whose day has come; nothing is added until the user taps Add (or Skip passes the month). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PendingRecurringCard(
    pending: List<RecurringCatchUp.Pending>,
    categories: List<CategoryRow>,
    onAdd: (Long) -> Unit,
    onSkip: (Long) -> Unit,
) {
    val c = Cp.colors
    // Bütçe 2 inbox: each due record is a card; swipe right adds it, left skips it. The buttons stay for accessibility.
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Space.page),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.budget2_inbox_title, pending.size),
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                color = c.labelTertiary,
            )
            Text(stringResource(R.string.budget2_inbox_hint), style = MaterialTheme.typography.labelSmall, color = c.labelTertiary)
        }
        pending.forEach { p ->
            val r = p.recurring
            key(r.id) {
                val swipe =
                    rememberSwipeToDismissBoxState(
                        confirmValueChange = { v ->
                            when (v) {
                                SwipeToDismissBoxValue.StartToEnd -> onAdd(r.id)
                                SwipeToDismissBoxValue.EndToStart -> onSkip(r.id)
                                else -> Unit
                            }
                            v != SwipeToDismissBoxValue.Settled
                        },
                    )
                SwipeToDismissBox(
                    swipe,
                    backgroundContent = {
                        val adding = swipe.dismissDirection == SwipeToDismissBoxValue.StartToEnd
                        Row(
                            Modifier.fillMaxSize().clip(Radius.lg).background(if (adding) c.success else c.bgModule).padding(horizontal = Space.lg),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = if (adding) Arrangement.Start else Arrangement.End,
                        ) {
                            Text(
                                stringResource(if (adding) R.string.budget_recurring_add else R.string.budget_recurring_skip),
                                style = MaterialTheme.typography.labelLarge,
                                color = if (adding) c.onAccent else c.labelSecondary,
                            )
                        }
                    },
                ) {
                    Column(
                        Modifier.fillMaxWidth().clip(Radius.lg).background(c.bgLayer2).hairline(Radius.lg, c.border).padding(Space.lg),
                        verticalArrangement = Arrangement.spacedBy(Space.sm),
                    ) {
                        Text(
                            stringResource(
                                R.string.budget_recurring_pending_line,
                                categoryLabel(r.category, categories) + if (r.note.isNotBlank()) " — ${r.note}" else "",
                                MainMoneyLabels.withUnit(r.amount * p.dates.size, LocalHideAmounts.current),
                                p.dates.joinToString(", ") { shortDate(it) },
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = c.labelPrimary,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                            CpButton(stringResource(R.string.budget_recurring_add), { onAdd(r.id) })
                            CpButton(stringResource(R.string.budget_recurring_skip), { onSkip(r.id) }, primary = false)
                        }
                    }
                }
            }
        }
    }
}

/** G: every recurring record (tap to change, switch to pause) and the editor for a new or chosen one. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RecurringSheet(
    items: List<Recurring>,
    categories: List<CategoryRow>,
    today: LocalDate,
    onSave: (Recurring) -> Unit,
    onDelete: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var editing by remember { mutableStateOf<Recurring?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.page).padding(bottom = Space.lg)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            val open = editing
            if (open != null || creating) {
                RecurringEditor(
                    open,
                    categories,
                    today,
                    onSave = {
                        onSave(it)
                        editing = null
                        creating = false
                    },
                    onDelete =
                        open?.let { r ->
                            {
                                onDelete(r.id)
                                editing = null
                            }
                        },
                )
                return@Column
            }
            Text(stringResource(R.string.budget_recurring_title), style = MaterialTheme.typography.titleLarge)
            if (items.isEmpty()) {
                Text(stringResource(R.string.budget_recurring_empty), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary)
            }
            items.forEach { r ->
                Row(
                    Modifier.fillMaxWidth().clip(Radius.md).clickable(role = Role.Button) { editing = r }.padding(vertical = Space.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            categoryLabel(r.category, categories) + if (r.note.isNotBlank()) " — ${r.note}" else "",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            stringResource(
                                R.string.budget_recurring_line,
                                MainMoneyLabels.withUnit(r.amount, LocalHideAmounts.current),
                                r.day,
                                RecurringCatchUp.next(r, today)?.let {
                                    shortDate(it)
                                } ?: stringResource(R.string.budget_recurring_over),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = Cp.colors.labelTertiary,
                        )
                    }
                    CpSwitch(r.active, { onSave(r.copy(active = it)) })
                }
            }
            CpButton(stringResource(R.string.budget_recurring_new), { creating = true }, Modifier.fillMaxWidth(), primary = false)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecurringEditor(
    initial: Recurring?,
    categories: List<CategoryRow>,
    today: LocalDate,
    onSave: (Recurring) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var category by rememberSaveable { mutableStateOf(initial?.category.orEmpty()) }
    var amount by rememberSaveable { mutableStateOf(initial?.amount?.let(Money::input).orEmpty()) }
    var day by rememberSaveable { mutableStateOf((initial?.day ?: today.dayOfMonth).toString()) }
    var note by rememberSaveable { mutableStateOf(initial?.note.orEmpty()) }
    val chosen = categories.firstOrNull { it.name == category }
    val parsed = Money.parse(amount)?.takeIf { it > 0 }
    val dayNum = day.toIntOrNull()?.takeIf { it in 1..31 }
    Text(stringResource(if (initial == null) R.string.budget_recurring_new else R.string.budget_recurring_title), style = MaterialTheme.typography.titleLarge)
    OutlinedTextField(
        amount,
        { amount = it },
        Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.budget_field_amount)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        categories.filterNot { it.archived }.forEach { row ->
            val style = CategoryStyle.of(row.name, row.kind, categories)
            CpChip("${style.glyph} ${categoryLabel(row.name, categories)}", { category = row.name }, active = row.name == category)
        }
    }
    OutlinedTextField(
        day,
        { day = it },
        Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.budget_recurring_day)) },
        singleLine = true,
        isError = dayNum == null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
    OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.budget_field_note)) }, singleLine = true)
    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        if (onDelete != null) CpButton(stringResource(R.string.budget_recurring_delete), onDelete, primary = false, danger = true)
        CpButton(
            stringResource(R.string.budget_save),
            onClick = {
                val c = chosen ?: return@CpButton
                val base = initial ?: Recurring(category = c.name, kind = c.kind, amount = 0, note = "", day = 1, start = YearMonth.from(today))
                onSave(base.copy(category = c.name, kind = c.kind, amount = parsed ?: return@CpButton, note = note.trim(), day = dayNum ?: return@CpButton))
            },
            modifier = Modifier.weight(1f),
            enabled = chosen != null && parsed != null && dayNum != null,
        )
    }
}
