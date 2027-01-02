package dev.clavent.budget.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.assistant.SuggestionRules
import dev.clavent.budget.*
import dev.clavent.budget.Money
import dev.clavent.budget.db.CategoryRow
import dev.clavent.money.MoneyQuestion
import dev.clavent.money.Slip
import dev.clavent.money.SlipSort
import dev.clavent.ui.theme.*
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class MoveDay(val date: LocalDate, val spent: Long, val payment: Boolean)

internal fun moveCalendar(
    month: YearMonth,
    entries: List<Entry>,
    payments: Set<LocalDate>,
): List<MoveDay?> {
    val days = entries.groupBy { it.date }
    val offset = month.atDay(1).dayOfWeek.value - 1
    return List((offset + month.lengthOfMonth() + 6) / 7 * 7) { index ->
        val day = index - offset + 1
        if (day !in 1..month.lengthOfMonth()) return@List null
        val date = month.atDay(day)
        val rows = days[date].orEmpty()
        MoveDay(
            date,
            rows.sumOf { if (it.kind == Kind.VARIABLE && !Dues.isCard(it)) it.amount else 0L },
            date in payments || rows.any { it.kind == Kind.FIXED || Dues.isCard(it) },
        )
    }
}

internal fun visibleMoves(
    entries: List<Entry>,
    today: LocalDate,
    selected: LocalDate?,
    all: Boolean,
    search: String,
    category: String?,
    labels: Map<String, String> = emptyMap(),
): List<Entry> {
    val text = SuggestionRules.fold(search.trim())
    return entries.filter {
        (selected == null || it.date == selected) &&
            (selected != null || all || text.isNotEmpty() || category != null || it.date in today.minusDays(3)..today) &&
            (category == null || it.category == category) &&
            (text.isEmpty() || text in SuggestionRules.fold(listOfNotNull(it.note, it.category, labels[it.category], it.method).joinToString(" ")))
    }.sortedWith(compareByDescending<Entry> { it.date }.thenByDescending { it.id })
}

@Composable
internal fun moveAmount(
    amount: Long,
    signed: Boolean = false,
): String {
    val value =
        when {
            LocalHideAmounts.current -> MainMoneyLabels.MASK
            signed -> MainMoneyLabels.signed(amount)
            else -> Money.format(amount)
        }
    return value + "\u00A0" + Money.sign
}

@Composable
internal fun MovesTab(
    month: Month,
    today: LocalDate,
    categories: List<CategoryRow>,
    recurring: List<Recurring>,
    inbox: List<Slip>,
    questions: List<MoneyQuestion.Bank>,
    onMonth: (YearMonth) -> Unit,
    onExport: () -> Unit,
    onOpen: (Entry) -> Unit,
    onDelete: (Entry) -> Unit,
    onRecurring: () -> Unit,
    onTake: (String, String?) -> Unit,
    onPass: (String) -> Unit,
    onTakeAll: () -> Unit,
    onAnswer: (String, Boolean) -> Unit,
    dues: List<Due> = emptyList(),
) {
    val ym = month.ym
    var selected by rememberSaveable(ym) { mutableStateOf<LocalDate?>(null) }
    var all by rememberSaveable(ym) { mutableStateOf(ym != YearMonth.from(today)) }
    var search by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable(ym) { mutableStateOf<String?>(null) }
    val locale = LocalConfiguration.current.locales[0]
    val cells =
        remember(month, recurring, dues) {
            val dueDates = dues.map { it.day }.toSet()
            val fixed = BudgetPool.fixedLeft(ym, recurring).map { RecurringCatchUp.dateIn(ym, it.day) }
            moveCalendar(ym, month.entries, dueDates + fixed)
        }
    val names = remember(month) { month.entries.map { it.category }.distinct() }
    val labels = names.associateWith { categoryLabel(it, categories) }
    val rows =
        remember(month, today, selected, all, search, filter, labels) {
            visibleMoves(month.entries, today, selected, all, search, filter, labels)
        }
    val day = cells.firstOrNull { it?.date == selected }
    val dueRows = dues.filter { it.day == day?.date && filter == null && search.isBlank() }
    val expanded = all || search.isNotBlank() || filter != null
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = Space.page, end = Space.page, bottom = BudgetFab.CLEARANCE),
    ) {
        if (inbox.isNotEmpty()) {
            item("inbox") {
                var review by rememberSaveable { mutableStateOf(false) }
                SlipInbox(inbox, categories, locale, onTake, onPass, onTakeAll, review) { review = true }
            }
        }
        items(questions, key = { it.id }) { question ->
            Column(Modifier.padding(vertical = Space.md)) {
                Text(stringResource(R.string.move_question, question.name), color = Cp.colors.labelPrimary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    CpButton(stringResource(R.string.move_yes), { onAnswer(question.id, true) })
                    CpButton(stringResource(R.string.move_no), { onAnswer(question.id, false) }, primary = false)
                }
            }
        }
        item {
            Row(Modifier.padding(top = Space.md), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    ym.format(DateTimeFormatter.ofPattern("LLLL yyyy", locale)).replaceFirstChar { it.titlecase(locale) },
                    Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                    color = Cp.colors.labelPrimary,
                )
                CpIconButton(CpIcons.ChevronRight, stringResource(R.string.budget_prev_month), { onMonth(ym.minusMonths(1)) }, Modifier.rotate(180f))
                CpIconButton(CpIcons.ChevronRight, stringResource(R.string.budget_next_month), { onMonth(ym.plusMonths(1)) })
                CpIconButton(CpIcons.Share, stringResource(R.string.budget_export_cd), onExport)
            }
            Text(stringResource(R.string.move_hint), color = Cp.colors.labelSecondary, style = MaterialTheme.typography.bodySmall)
            HeatCalendar(cells, today, locale, selected) { selected = if (selected == it) null else it }
            val title =
                if (day == null) {
                    stringResource(if (expanded) R.string.move_month else R.string.move_recent)
                } else {
                    stringResource(R.string.move_pair, day.date.format(DateTimeFormatter.ofPattern("d MMMM EEEE", locale)), moveAmount(day.spent))
                }
            Text(title, Modifier.padding(vertical = Space.md).semantics { heading() }, style = MaterialTheme.typography.titleLarge, color = Cp.colors.labelPrimary)
            OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.move_search)) })
            Row(Modifier.padding(top = Space.sm).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                CpChip(stringResource(R.string.budget_see_all), { filter = null }, active = filter == null)
                labels.forEach { (name, label) -> CpChip(label, { filter = name }, active = filter == name) }
            }
        }
        items(dueRows) { due ->
            Row(Modifier.fillMaxWidth().padding(vertical = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                Column(Modifier.weight(1f)) {
                    Text(due.label, color = Cp.colors.labelPrimary, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        stringResource(if (due.guess) R.string.move_estimated else R.string.move_due),
                        color = Cp.colors.labelSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Text(moveAmount(due.amount), color = Cp.colors.labelPrimary, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (rows.isEmpty() && dueRows.isEmpty()) {
            item {
                Text(stringResource(R.string.budget_empty_records), color = Cp.colors.labelSecondary)
            }
        }
        items(rows, key = { it.id }) { SwipeRecord(it, categories, onOpen, onDelete) }
        item {
            if (day != null || !expanded) {
                TextButton({
                    selected = null
                    all = true
                    filter = null
                    search = ""
                }) { Text(stringResource(R.string.move_all)) }
            }
            CpButton(stringResource(R.string.budget_recurring_row, recurring.size), onRecurring, Modifier.fillMaxWidth(), primary = false)
        }
    }
}

@Composable
private fun HeatCalendar(
    cells: List<MoveDay?>,
    today: LocalDate,
    locale: Locale,
    selected: LocalDate?,
    onSelect: (LocalDate) -> Unit,
) {
    val max = cells.maxOf { it?.spent ?: 0L }.coerceAtLeast(1L)
    val c = Cp.colors
    Row(Modifier.padding(vertical = Space.sm)) {
        stringResource(R.string.move_weekdays).split(" ").forEach {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text(it, color = c.labelSecondary, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
    cells.chunked(7).forEach { week ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            week.forEach { cell ->
                if (cell == null) {
                    Spacer(Modifier.weight(1f))
                } else {
                    val date = cell.date
                    val active = date == selected
                    val future = date > today
                    val heat = if (future || cell.spent == 0L) 0.04f else 0.12f + 0.88f * cell.spent / max
                    val fill = c.accent.copy(alpha = heat)
                    val light = fill.compositeOver(c.bgBase).luminance() > 0.18f
                    val ink = if (light == (c.labelPrimary.luminance() < 0.18f)) c.labelPrimary else c.onAccent
                    val desc =
                        stringResource(
                            if (cell.payment) R.string.move_payment else R.string.move_pair,
                            date.format(DateTimeFormatter.ofPattern("d MMMM yyyy", locale)),
                            moveAmount(cell.spent),
                        )
                    Box(
                        Modifier.weight(1f).padding(bottom = 3.dp).heightIn(min = 40.dp).clip(Radius.sm)
                            .background(fill)
                            .then(
                                if (cell.payment || active) {
                                    Modifier.border(
                                        if (active) 3.dp else 1.dp,
                                        ink,
                                        Radius.sm,
                                    )
                                } else {
                                    Modifier
                                },
                            )
                            .toggleable(active, role = Role.Button) { onSelect(date) }
                            .semantics { contentDescription = desc },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            date.dayOfMonth.toString(),
                            Modifier.clearAndSetSemantics {},
                            style = MaterialTheme.typography.bodySmall,
                            color = if (future) c.labelTertiary else ink,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeRecord(
    e: Entry,
    categories: List<CategoryRow>,
    onOpen: (Entry) -> Unit,
    onDelete: (Entry) -> Unit,
) {
    // User 2026-12-06: a stray swipe deleted records. The swipe now only asks; the row springs back either way.
    var asking by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    val state =
        rememberSwipeToDismissBoxState(
            confirmValueChange = {
                if (it == SwipeToDismissBoxValue.EndToStart) asking = true
                false
            },
        )
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(stringResource(R.string.budget_delete_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.move_delete,
                        categoryLabel(e.category, categories),
                        moveAmount(e.amount),
                        e.date.format(DateTimeFormatter.ofPattern("dd.MM.yyyy")),
                    ),
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton({
                    asking = false
                    onDelete(e)
                }) { Text(stringResource(R.string.budget_delete), color = Cp.colors.error) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton({ asking = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
    SwipeToDismissBox(
        state,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                Modifier.fillMaxSize().clip(Radius.lg).background(Cp.colors.error).padding(horizontal = Space.lg),
                contentAlignment = Alignment.CenterEnd,
            ) { Text(stringResource(R.string.budget_delete), color = MaterialTheme.colorScheme.onError) }
        },
    ) { RecordRow(e, categories, onOpen) }
}

@Composable
internal fun SlipInbox(
    inbox: List<Slip>,
    categories: List<CategoryRow>,
    locale: Locale,
    onTake: (String, String?) -> Unit,
    onPass: (String) -> Unit,
    onTakeAll: () -> Unit,
    review: Boolean,
    onReview: () -> Unit,
) {
    val c = Cp.colors
    Column(Modifier.fillMaxWidth().clip(Radius.lg).background(c.bgLayer2).padding(Space.md)) {
        val title =
            when {
                inbox.all { it.sort == SlipSort.SPEND } -> R.string.move_inbox
                else -> R.string.move_mixed
            }
        Text(stringResource(title, inbox.size), Modifier.semantics { heading() }, color = c.labelPrimary, style = MaterialTheme.typography.titleMedium)
        inbox.forEach { slip ->
            key(slip.id) {
                var category by rememberSaveable { mutableStateOf<String?>(null) }
                var choosing by remember { mutableStateOf(false) }
                val label =
                    categoryLabel(category ?: slip.category, categories).ifBlank {
                        stringResource(if (slip.sort == SlipSort.SPEND) R.string.move_choose else R.string.category_income)
                    }
                val titleText =
                    when (slip.sort) {
                        SlipSort.SPEND -> slip.place.ifBlank { slip.bank }
                        SlipSort.PAY -> stringResource(R.string.move_pay)
                        SlipSort.INCOME -> stringResource(R.string.move_income)
                    }
                val date = slip.day.format(DateTimeFormatter.ofPattern("d MMM", locale)) + " " + slip.time
                val whenText =
                    if (slip.sort == SlipSort.SPEND || slip.place.isBlank()) {
                        date
                    } else {
                        stringResource(R.string.move_pair, slip.place, date)
                    }
                Row(
                    Modifier.fillMaxWidth().padding(vertical = Space.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.sm),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(titleText, color = c.labelPrimary, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            if (review) whenText else stringResource(R.string.move_pair, whenText, label),
                            color = c.labelSecondary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Text(moveAmount(slip.amount), color = c.labelPrimary, style = MaterialTheme.typography.bodyMedium)
                }
                if (review) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                        Box {
                            CpChip(label, { choosing = true })
                            DropdownMenu(choosing, { choosing = false }) {
                                categories.forEach { row ->
                                    DropdownMenuItem(
                                        text = { Text(categoryLabel(row.name, categories)) },
                                        onClick = {
                                            category = row.name
                                            choosing = false
                                        },
                                    )
                                }
                            }
                        }
                        TextButton({ onTake(slip.id, category) }) { Text(stringResource(R.string.budget_recurring_add)) }
                        TextButton({ onPass(slip.id) }) { Text(stringResource(R.string.move_pass)) }
                    }
                }
            }
        }
        if (!review) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                CpButton(stringResource(R.string.move_take_all, inbox.size), onTakeAll)
                CpButton(stringResource(R.string.move_review), onReview, primary = false)
            }
        }
    }
}

@Composable
internal fun RecordRow(
    e: Entry,
    categories: List<CategoryRow>,
    onOpen: (Entry) -> Unit,
) {
    val category = categoryLabel(e.category, categories)
    val source =
        when (e.source) {
            EntrySource.BANK -> R.string.move_bank
            EntrySource.CHAT -> R.string.move_chat
            EntrySource.MANUAL -> R.string.move_manual
            EntrySource.RECEIPT -> R.string.move_receipt
            EntrySource.RECURRING -> R.string.move_recurring
            EntrySource.IMPORT -> R.string.move_import
        }
    val date = e.date.format(DateTimeFormatter.ofPattern("d MMM", LocalConfiguration.current.locales[0]))
    val sign = MainMoney.sign(e.kind)
    Row(
        Modifier.fillMaxWidth().background(Cp.colors.bgBase).clickable(role = Role.Button) { onOpen(e) }
            .heightIn(min = 56.dp).padding(vertical = Space.sm),
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(e.note.ifBlank { category }, color = Cp.colors.labelPrimary, style = MaterialTheme.typography.bodyMedium)
            Text(
                listOfNotNull(category.takeIf { e.note.isNotBlank() }, stringResource(source), date).joinToString(", "),
                color = Cp.colors.labelSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text(
            moveAmount(if (sign < 0) -e.amount else e.amount, sign != 0),
            color = Cp.colors.labelPrimary,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
