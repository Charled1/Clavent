package dev.clavent.budget.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.BudgetExport
import dev.clavent.budget.BudgetPdf
import dev.clavent.budget.DuplicateEntry
import dev.clavent.budget.Entry
import dev.clavent.budget.EntrySource
import dev.clavent.budget.Kind
import dev.clavent.budget.MainMoneySnapshot
import dev.clavent.budget.Recurring
import dev.clavent.budget.RecurringCatchUp
import dev.clavent.budget.db.CategoryRow
import dev.clavent.diag.DiagLog
import dev.clavent.invest.AssetClass
import dev.clavent.money.MoneyBook
import dev.clavent.money.MoneyDone
import dev.clavent.money.MoneyQuestion
import dev.clavent.money.MoneyView
import dev.clavent.money.Way
import dev.clavent.quick.QuickChatActivity
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.pageGround
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth

/**
 * The native budget screen (ADR-0034, ADR-0101): the pay cycle, the records and the investments over the Room store. Every
 * record the agent writes shows up at once because the tabs watch the database.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BudgetScreen(
    app: ClaventApp,
    initialTab: Int = 0,
) {
    val store = app.budgetStore
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    val today = LocalDate.now()
    val ym = YearMonth.from(today)
    // A page behind the tabs: the pay plan, a decision, the payments or one category.
    var route by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(enabled = route != null) { route = null }
    var fundOpen by rememberSaveable { mutableStateOf(false) }
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    // The records can look back at any month; the pay cycle is always about now.
    var movesText by rememberSaveable { mutableStateOf(ym.toString()) }
    val movesYm = YearMonth.parse(movesText)
    var editing by remember { mutableStateOf<Entry?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var recurringOpen by rememberSaveable { mutableStateOf(false) }
    // Investments tab drill-down: class, then asset. Back goes up one level.
    var openClass by rememberSaveable { mutableStateOf<AssetClass?>(null) }
    var openAsset by rememberSaveable { mutableStateOf<Long?>(null) }
    BackHandler(enabled = tab == 2 && (openClass != null || openAsset != null)) {
        if (openAsset != null) openAsset = null else openClass = null
    }
    // Receipt: the photo goes to chat with a ready prompt; the agent splits it and calls budget_add (no separate agent path).
    val pickReceipt =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) {
                context.startActivity(
                    QuickChatActivity.intent(context, null, prompt = context.getString(R.string.budget_receipt_prompt), stream = uri),
                )
            }
        }

    val month by remember(ym) { store.observeMonth(ym) }.collectAsState(null)
    val categories by remember { app.databases.budget.dao().observeCategories() }.collectAsState(emptyList())
    val recurring by remember { store.observeRecurring() }.collectAsState(emptyList())
    val limits by remember { store.observeLimits() }.collectAsState(emptyMap())
    // G: due recurring records wait here for Add/Skip (never added on their own).
    val pending = remember(recurring, today) { recurring.mapNotNull { r -> RecurringCatchUp.due(r, today).takeIf { it.isNotEmpty() }?.let { RecurringCatchUp.Pending(r, it) } } }
    val moves by remember(movesYm) { store.observeMonth(movesYm) }.collectAsState(null)
    // Main balance and goals (user decisions 2026-12-06): re-read when records or goals change.
    var goalOpen by rememberSaveable { mutableStateOf(false) }
    val kindTotals by remember { app.databases.budget.dao().observeKindTotals() }.collectAsState(emptyList())
    val goalRows by remember { app.databases.budget.dao().observeGoals() }.collectAsState(emptyList())
    val mmTick by app.mainMoneyPrefs.changes.collectAsState()
    val hidden by app.mainMoneyPrefs.hideAmounts.collectAsState()
    val mainMoney by androidx.compose.runtime.produceState<MainMoneySnapshot?>(null, kindTotals, goalRows, mmTick) {
        value = withContext(Dispatchers.IO) { runCatching { app.mainMoney.snapshot() }.getOrNull() }
    }
    // The pay cycle (ADR-0101): everything its pages show, read together off the main thread whenever a part of it changes.
    val money by app.money.book.state.collectAsState()
    val view by androidx.compose.runtime.produceState<MoneyView?>(null, today, month, kindTotals, recurring, limits, mmTick, money) {
        value = withContext(Dispatchers.IO) { runCatching { app.money.book.view(today) }.onFailure { DiagLog.error(TAG, "view failed", it) }.getOrNull() }
    }
    val look = remember(hidden) { MoneyLook(hidden) }
    val assets by androidx.compose.runtime.produceState(emptyList<AssetChoice>(), goalRows, goalOpen) {
        value =
            withContext(Dispatchers.IO) {
                runCatching { app.invest.view().let { v -> v.classes.flatMap { it.assets } + v.cash }.map { AssetChoice(it.asset.id, it.asset.name) } }.getOrDefault(emptyList())
            }
    }

    fun write(block: () -> Unit) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching(block).isSuccess }
            app.budgetDesk.changed()
            if (!ok) snackbar.showSnackbar(context.getString(R.string.budget_write_failed_db))
        }
    }

    /** Runs one change of the pay cycle; a "no" is only possible when something changed under the page. */
    fun book(change: MoneyBook.() -> MoneyDone) {
        scope.launch {
            val done = withContext(Dispatchers.IO) { runCatching { app.money.book.change() }.onFailure { DiagLog.error(TAG, "change failed", it) }.getOrNull() }
            if (done !is MoneyDone.Ok) snackbar.showSnackbar(context.getString(R.string.money_failed))
        }
    }

    // Spec 2026-12-06: writes the month's statement off the main thread, then opens the share sheet.
    fun export(of: YearMonth) {
        scope.launch {
            val file =
                withContext(Dispatchers.IO) {
                    runCatching { BudgetExport.write(context, app.budgetDesk.poolReader, app.budgetStore::read, store::recurring, of) }.getOrNull()
                }
            if (file == null) snackbar.showSnackbar(context.getString(R.string.budget_write_failed_db)) else BudgetPdf.share(context, file)
        }
    }

    var saving by remember { mutableStateOf(false) }
    var duplicate by remember { mutableStateOf<Triple<Entry, Boolean, Int>?>(null) }

    fun save(
        e: Entry,
        repeat: Boolean,
        approvedCount: Int = 0,
    ) {
        if (saving) return
        val old = editing
        saving = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { BudgetEdits.save(store, old, e, approvedCount) }
                editing = null
                adding = false
                app.budgetDesk.changed()
                if (repeat) write { store.saveRecurring(RecurringCatchUp.fromEntry(e)) }
            } catch (match: DuplicateEntry) {
                duplicate = Triple(e, repeat, match.count)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                scope.launch { snackbar.showSnackbar(context.getString(R.string.budget_write_failed_db)) }
            } finally {
                saving = false
            }
        }
    }

    duplicate?.let { (record, repeat, count) ->
        AlertDialog(
            onDismissRequest = { duplicate = null },
            title = { Text(stringResource(R.string.budget_duplicate_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.budget_duplicate_body,
                        record.date.toString(),
                        MainMoneyLabels.amount(record.amount, hidden),
                        record.category,
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    duplicate = null
                    save(record, repeat, count)
                }) { Text(stringResource(R.string.budget_duplicate_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { duplicate = null }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }

    fun delete(e: Entry) {
        if (saving) return
        saving = true
        scope.launch {
            val deleted =
                try {
                    withContext(Dispatchers.IO) { runCatching { BudgetEdits.delete(store, e) }.isSuccess }
                } finally {
                    saving = false
                }
            if (!deleted) {
                snackbar.showSnackbar(context.getString(R.string.budget_write_failed_db))
                return@launch
            }
            editing = null
            app.budgetDesk.changed()
            val result =
                snackbar.showSnackbar(
                    context.getString(R.string.budget_deleted),
                    context.getString(R.string.budget_undo),
                    withDismissAction = true,
                )
            if (result == SnackbarResult.ActionPerformed) {
                write { BudgetEdits.restore(store, e) }
            }
        }
    }

    /** The line typed below the tabs: saved at once, with a way back. */
    fun quick(e: Entry) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { BudgetEdits.save(store, null, e) }
                app.budgetDesk.changed()
                val said = context.getString(R.string.money_saved, e.note.ifBlank { e.category })
                // The snackbar waits for a finger; the next line must not wait for the snackbar.
                scope.launch {
                    if (snackbar.showSnackbar(said, context.getString(R.string.budget_undo), withDismissAction = true) == SnackbarResult.ActionPerformed) {
                        write { BudgetEdits.takeBack(store, e) }
                    }
                }
            } catch (match: DuplicateEntry) {
                duplicate = Triple(e, false, match.count)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                scope.launch { snackbar.showSnackbar(context.getString(R.string.budget_write_failed_db)) }
            } finally {
                saving = false
            }
        }
    }

    fun choose(c: Chosen) {
        val name = c.name.ifEmpty { context.getString(R.string.money_big_name) }
        when (c.way) {
            Way.CASH -> editing = Entry(today, c.price, Kind.VARIABLE, "", c.name, "", source = EntrySource.MANUAL)
            Way.INSTALMENTS -> {
                write {
                    store.saveRecurring(
                        Recurring(
                            category = INSTALMENT,
                            kind = Kind.FIXED,
                            amount = c.each,
                            note = name,
                            day = today.dayOfMonth,
                            start = ym.plusMonths(1),
                            end = ym.plusMonths(c.instalments.toLong()),
                        ),
                    )
                }
                route = MoneyRoute.PAYMENTS
                scope.launch { snackbar.showSnackbar(context.getString(R.string.money_added_parts)) }
            }
            Way.WAIT -> {
                write { app.mainMoney.addGoal(name, GOAL_ICON, c.price, c.on, null) }
                route = null
                scope.launch { snackbar.showSnackbar(context.getString(R.string.money_added_goal)) }
            }
        }
    }
    val act =
        MoneyActions(
            open = { route = it },
            answer = { id, yes, amount -> book { answer(id, yes, today, amount) } },
            refuse = { id -> book { refuse(id) } },
            slip = { slip, take -> book { if (take) takeSlip(slip.id) else passSlip(slip.id) } },
            writePay = { editing = Entry(today, view?.lastPay ?: 0, Kind.INCOME, MoneyBook.PAY, "", "", source = EntrySource.MANUAL) },
            moved = { move -> book { move(move.amount, today, today) } },
            paid = { due ->
                val r = recurring.firstOrNull { it.id == due.recurringId }
                if (r == null) {
                    // A guessed bill has no fixed amount: the user writes what it really was.
                    editing = Entry(today, due.amount, Kind.VARIABLE, due.label, "", "", source = EntrySource.MANUAL)
                } else {
                    write { RecurringCatchUp.paid(store, r, due.day, today) }
                }
            },
            keep = { f ->
                val last = YearMonth.from(f.last)
                val note = if (f.name == f.category) "" else f.name
                write { store.saveRecurring(Recurring(category = f.category, kind = Kind.FIXED, amount = f.amount, note = note, day = f.day, start = last, lastPosted = last)) }
            },
            raise = { r -> recurring.firstOrNull { it.id == r.recurringId }?.let { old -> write { store.saveRecurring(old.copy(amount = r.to)) } } },
            limit = { category, amount -> write { check(store.setLimit(category, amount)) } },
            confirmPlan = { spend -> book { confirm(today, spend) } },
            dropPlan = { book { dropPlan() } },
            fund = { fundOpen = true },
            addGoal = { goalOpen = true },
            editPayments = { recurringOpen = true },
            inbox = { tab = 1 },
            ask = { prompt -> askAssistant(context, prompt) },
        )

    CompositionLocalProvider(LocalHideAmounts provides hidden) {
        Box(Modifier.fillMaxSize()) {
            val v = view
            val page = route
            if (page != null && v != null) {
                RoutedPage(page, v, mainMoney, categories, look, act, ::choose) { route = null }
            } else {
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        SecondaryTabRow(selectedTabIndex = tab, modifier = Modifier.weight(1f), containerColor = pageGround) {
                            Tab(tab == 0, { tab = 0 }, text = { Text(stringResource(R.string.budget_tab_summary)) })
                            Tab(tab == 1, { tab = 1 }, text = { Text(stringResource(R.string.budget_tab_records)) })
                            Tab(tab == 2, { tab = 2 }, text = { Text(stringResource(R.string.budget_tab_invest)) })
                        }
                        CpIconButton(
                            if (hidden) CpIcons.Lock else CpIcons.Eye,
                            stringResource(if (hidden) R.string.finance_show_amounts else R.string.mm_hide_title),
                            {
                                app.mainMoneyPrefs.setHideAmounts(!hidden)
                                app.budgetDesk.changed()
                            },
                        )
                    }
                    val waiting: @Composable () -> Unit = {
                        if (pending.isNotEmpty()) {
                            PendingRecurringCard(
                                pending,
                                categories,
                                onAdd = { id -> write { RecurringCatchUp.approve(store, id, today) } },
                                onSkip = { id -> write { RecurringCatchUp.skip(store, id, today) } },
                            )
                        }
                    }
                    if (tab == 1) waiting()
                    Box(Modifier.weight(1f).padding(top = Space.sm)) {
                        if (tab == 0 && v != null) {
                            CycleTab(v, mainMoney, categories, look, act, waiting)
                        } else if (tab == 1) {
                            val inbox = v?.inbox.orEmpty()
                            moves?.let { shown ->
                                MovesTab(
                                    month = shown,
                                    today = today,
                                    categories = categories,
                                    recurring = recurring,
                                    inbox = inbox,
                                    questions = v?.questions.orEmpty().filterIsInstance<MoneyQuestion.Bank>(),
                                    onMonth = { movesText = it.toString() },
                                    onExport = { export(movesYm) },
                                    onOpen = { editing = it },
                                    onDelete = ::delete,
                                    onRecurring = { route = MoneyRoute.PAYMENTS },
                                    onTake = { id, category -> book { takeSlip(id, category) } },
                                    onPass = { id -> book { passSlip(id) } },
                                    onTakeAll = { book { inbox.map { takeSlip(it.id) }.firstOrNull { it !is MoneyDone.Ok } ?: MoneyDone.Ok } },
                                    onAnswer = { id, yes -> book { answer(id, yes, today) } },
                                    dues = v?.pool?.dues.orEmpty(),
                                )
                            }
                        } else if (tab == 2) {
                            val cls = openClass
                            val asset = openAsset
                            when {
                                asset != null -> InvestAssetScreen(app, asset, onBack = { openAsset = null })
                                cls != null -> InvestClassScreen(app, cls, onBack = { openClass = null }, onOpenAsset = { openAsset = it })
                                else -> InvestTab(app, onOpenClass = { openClass = it }, onOpenAsset = { openAsset = it })
                            }
                        }
                    }
                    if (tab != 2) {
                        QuickEntry(
                            view = v,
                            categories = categories,
                            today = today,
                            look = look,
                            onEntry = { e, ready -> if (ready) quick(e) else editing = e },
                            onReceipt = { pickReceipt.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                            onVoice = {
                                context.startActivity(
                                    QuickChatActivity.intent(context, null, voice = true, prompt = context.getString(R.string.budget_voice_context) + " "),
                                )
                            },
                            onManual = { adding = true },
                        )
                    }
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = Space.xxl))
        }

        val frequent =
            month?.entries.orEmpty().groupingBy { it.category }.eachCount().entries.sortedByDescending { it.value }.take(8).map { it.key }
        val fund = money.fund
        if (fundOpen && fund != null) {
            FundSheet(
                code = fund.code,
                inFund = view?.inFund ?: 0,
                look = look,
                onMove = { amount ->
                    fundOpen = false
                    book { move(amount, today, today) }
                },
                onSet = { amount ->
                    fundOpen = false
                    book { setValue(amount, today) }
                },
                onUndo =
                    if (fund.moves.isEmpty()) {
                        null
                    } else {
                        {
                            fundOpen = false
                            book { if (undoMove() == null) MoneyDone.No("nothing to undo") else MoneyDone.Ok }
                        }
                    },
                onDismiss = { fundOpen = false },
            )
        }
        if (recurringOpen) {
            RecurringSheet(
                items = recurring,
                categories = categories,
                today = today,
                onSave = { r -> write { store.saveRecurring(r) } },
                onDelete = { id -> write { store.removeRecurring(id) } },
                onDismiss = { recurringOpen = false },
            )
        }
        if (goalOpen) {
            GoalSheet(
                assets = assets,
                now = YearMonth.from(today),
                hidden = hidden,
                preview = app.mainMoney::preview,
                onSave = { name, icon, target, due, assetId ->
                    goalOpen = false
                    write { app.mainMoney.addGoal(name, icon, target, due, assetId) }
                },
                onDismiss = { goalOpen = false },
            )
        }
        if (adding || editing != null) {
            EntrySheet(
                initial = editing,
                categories = categories,
                frequent = frequent,
                today = today,
                onSave = { e, repeat -> save(e, repeat) },
                saving = saving,
                onDelete = if (saving) null else ::delete,
                onDismiss = {
                    adding = false
                    editing = null
                },
            )
        }
    }
}

@Composable
private fun RoutedPage(
    page: String,
    view: MoneyView,
    goals: MainMoneySnapshot?,
    categories: List<CategoryRow>,
    look: MoneyLook,
    act: MoneyActions,
    onChoose: (Chosen) -> Unit,
    onBack: () -> Unit,
) {
    when {
        page == MoneyRoute.PAYDAY -> PaydayPage(view, goals, look, act, onBack)
        page == MoneyRoute.DECISION -> DecisionPage(view, look, onChoose, onBack)
        page == MoneyRoute.PAYMENTS -> PaymentsPage(view, look, act, onBack)
        else -> page.removePrefix(MoneyRoute.CATEGORY).let { CategoryPage(it, categoryLabel(it, categories), view, look, act, onBack) }
    }
}

private const val TAG = "budget-screen"
private const val INSTALMENT = "Taksit"
private const val GOAL_ICON = "other"
