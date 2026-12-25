package dev.clavent.budget.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import dev.clavent.R
import dev.clavent.budget.Entry
import dev.clavent.budget.EntrySource
import dev.clavent.budget.Kind
import dev.clavent.budget.Money
import dev.clavent.budget.db.CategoryRow
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpChip
import dev.clavent.ui.theme.CpSwitch
import dev.clavent.ui.theme.Space
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Add or edit one record: amount first (focused, number keyboard), then a category, date and note. [initial] null means
 * a new manual record, one without an id is a draft that still lacks something; the record's kind comes from the chosen
 * category.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EntrySheet(
    initial: Entry?,
    categories: List<CategoryRow>,
    frequent: List<String>,
    today: LocalDate,
    onSave: (Entry, Boolean) -> Unit,
    saving: Boolean,
    onDelete: ((Entry) -> Unit)?,
    onDismiss: () -> Unit,
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var repeat by rememberSaveable { mutableStateOf(false) }
    var amount by rememberSaveable { mutableStateOf(initial?.amount?.takeIf { it > 0 }?.let(Money::input).orEmpty()) }
    var category by rememberSaveable { mutableStateOf(initial?.category.orEmpty()) }
    var note by rememberSaveable { mutableStateOf(initial?.note.orEmpty()) }
    var date by rememberSaveable { mutableStateOf((initial?.date ?: today).toString()) }
    var picking by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val new = initial == null || initial.id == 0L
    val transfer = CategoryRow(name = "Hesaplar arası", kind = Kind.TRANSFER, icon = "transfer", color = 0xFF66BB6A)
    val active =
        categories.filterNot { it.archived }.let { rows ->
            if (rows.any { it.name == transfer.name }) rows else rows + transfer
        }
    val ordered = active.sortedBy { c -> frequent.indexOf(c.name).let { if (it < 0) Int.MAX_VALUE else it } }
    val parsed = Money.parse(amount)?.takeIf { it > 0 }
    val chosen = active.firstOrNull { it.name == category }

    ModalBottomSheet(onDismissRequest = { if (!saving) onDismiss() }, sheetState = state) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = Space.page).padding(bottom = Space.lg).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            Text(
                stringResource(if (new) R.string.budget_add_title else R.string.budget_edit_title),
                style = MaterialTheme.typography.titleLarge,
            )
            OutlinedTextField(
                amount,
                { amount = it },
                Modifier.fillMaxWidth().focusRequester(focus),
                label = { Text(stringResource(R.string.budget_field_amount)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                ordered.forEach { c ->
                    val style = CategoryStyle.of(c.name, c.kind, categories)
                    CpChip("${style.glyph} ${categoryLabel(c.name, categories)}", onClick = { category = c.name }, active = c.name == category)
                }
            }
            if (chosen?.kind == Kind.TRANSFER) {
                Text(stringResource(R.string.budget_transfer_hint), style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                CpChip(
                    stringResource(R.string.budget_field_date) + ": " +
                        LocalDate.parse(date).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)),
                    onClick = { picking = true },
                )
            }
            OutlinedTextField(
                note,
                { note = it },
                Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.budget_field_note)) },
                singleLine = true,
            )
            if (initial?.source != EntrySource.RECURRING) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.budget_repeat_monthly), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    CpSwitch(repeat, { repeat = it })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                if (initial != null && !new && onDelete != null) {
                    CpButton(stringResource(R.string.budget_delete), { onDelete(initial) }, primary = false, danger = true)
                }
                CpButton(
                    stringResource(R.string.budget_save),
                    onClick = {
                        val c = chosen ?: return@CpButton
                        val value = parsed ?: return@CpButton
                        val base = initial ?: Entry(today, 0, c.kind, c.name, "", "", source = EntrySource.MANUAL)
                        val kind = if (initial?.category == c.name) initial.kind else c.kind
                        val saved = base.copy(date = LocalDate.parse(date), amount = value, kind = kind, category = c.name, note = note.trim())
                        onSave(saved, repeat)
                    },
                    modifier = Modifier.weight(1f),
                    enabled = !saving && parsed != null && chosen != null,
                )
            }
        }
    }
    LaunchedEffect(Unit) { if (amount.isEmpty()) focus.requestFocus() }

    if (picking) {
        val pickerState =
            rememberDatePickerState(LocalDate.parse(date).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton({
                    pickerState.selectedDateMillis?.let { date = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString() }
                    picking = false
                }) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = { TextButton({ picking = false }) { Text(stringResource(android.R.string.cancel)) } },
        ) { DatePicker(pickerState) }
    }
}
