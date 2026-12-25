package dev.clavent.ui.futures

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyText
import dev.clavent.futures.AccountState
import dev.clavent.futures.Card
import dev.clavent.futures.FuturesCaps
import dev.clavent.futures.FuturesEnv
import dev.clavent.futures.FuturesSetting
import dev.clavent.futures.JournalEvent
import dev.clavent.futures.KeyCheck
import dev.clavent.futures.KeyStatus
import dev.clavent.futures.Kind
import dev.clavent.futures.Position
import dev.clavent.futures.RuleChange
import dev.clavent.futures.RuleSet
import dev.clavent.futures.SettingsChangeMeta
import dev.clavent.futures.TradingDay
import dev.clavent.futures.WalletRead
import dev.clavent.ui.settings.PlainDoor
import dev.clavent.ui.settings.PlainFold
import dev.clavent.ui.settings.PlainLine
import dev.clavent.ui.settings.PlainSwitch
import dev.clavent.ui.settings.SettingsPart
import dev.clavent.ui.theme.CardNote
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpFilterChip
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Group
import dev.clavent.ui.theme.GroupRow
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Vadeli ayarı, the one place of these settings: the futures screen and Settings both show it. [part] is the part that
 * stands open, null the page itself; [account] is what the futures screen already knows of the account.
 */
@Composable
internal fun FuturesSettingsSection(
    app: ClaventApp,
    part: SettingsPart?,
    onPart: (SettingsPart) -> Unit,
    account: AccountState? = null,
) {
    val settings = app.futuresSettings
    val client = app.futures.client
    val store = app.futures.store
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val scope = rememberCoroutineScope()
    val rules by settings.rules.collectAsState()
    val useTestnet by settings.useTestnet.collectAsState()
    val autoEntry by settings.autoEntryContext.collectAsState()
    val scanEnabled by settings.scanEnabled.collectAsState()
    // The agent may change a rule, or the user undo one from the notice, while this page is open.
    val storeChanges by store.changes.collectAsState()
    var refresh by remember { mutableIntStateOf(0) }
    var switching by remember { mutableStateOf<String?>(null) }
    var stopped by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val wallet = rememberWallet(app, useTestnet, refresh)
    val read by produceState(OwnRead(), rules, useTestnet, refresh, storeChanges) {
        value = withContext(Dispatchers.IO) { OwnRead.of(app) }
    }

    fun once(work: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                work()
            } finally {
                busy = false
                refresh += 1
            }
        }
    }

    ProtectWhileVisible()
    val equity = account?.equity ?: (wallet as? WalletRead.Ok)?.account?.marginBalance
    val view =
        OwnView(
            demo = useTestnet,
            auto = autoEntry != null && (read.contextId == null || autoEntry == read.contextId),
            scanning = scanEnabled,
            rules = rules,
            realKey = remember(refresh, part) { settings.hasCredentials(FuturesEnv.REAL) },
            demoKey = remember(refresh, part) { settings.hasCredentials(FuturesEnv.DEMO) },
            wallet = wallet,
            equity = equity,
            peak = account?.peakEquity,
            open = read.open,
            waiting = read.pending.size,
            changes = read.changes,
            switching = switching,
            stopped = stopped,
            busy = busy,
        )
    val act =
        OwnActions(
            auto = { on -> if (on) once { activity?.let { turnOnAutoEntry(it, settings, client) } } else settings.setAutoEntry(null) },
            real = { real ->
                if (!real) {
                    switching = null
                    once { settings.setUseTestnet(true, false) }
                } else if (useTestnet) {
                    once {
                        switching = context.getString(R.string.futures_switch_checking)
                        switching = switchToReal(context, activity, settings, client)
                    }
                }
            },
            scan = settings::setScanEnabled,
            limit = { setting, value -> once { saveLossLimit(context, activity, settings, setting, value) } },
            // Not behind [busy]: a hanging order must never hold the brake back.
            stopAll = {
                scope.launch {
                    stopped = context.getString(R.string.vd_brake_running)
                    stopped = execMessage(context, withContext(Dispatchers.IO) { app.futures.executor.emergencyStop() })
                    refresh += 1
                }
            },
            part = onPart,
        )
    // SettingsScreen owns the vertical scroll. A nested scrollable would be measured with infinite height and crash.
    when (part) {
        SettingsPart.FUTURES_KEYS -> KeysPart(app, read, wallet, refresh) { refresh += 1 }
        SettingsPart.FUTURES_LIMITS -> OwnLimits(view, act) { FixedLimits() }
        SettingsPart.FUTURES_RULES -> RulesPart(app, read, view, act) { refresh += 1 }
        else -> OwnHome(view, act)
    }
}

/** What the settings read from the store, as one look. */
internal class OwnRead(
    val contextId: String? = null,
    val changes: List<RuleChange> = emptyList(),
    val history: List<RuleChangeView> = emptyList(),
    val pending: List<Card> = emptyList(),
    val positions: List<Position> = emptyList(),
    val open: Int = 0,
    val paperToday: Int? = null,
    val dayStarted: Boolean = false,
) {
    companion object {
        suspend fun of(app: ClaventApp): OwnRead {
            val store = app.futures.store
            val now = System.currentTimeMillis()
            val active = runCatching { app.futures.client.contextId() }.getOrNull()
            val all = app.futuresSettings.ruleChanges()
            val positions = store.positions()
            return OwnRead(
                contextId = active,
                changes = all,
                history = ruleChangeViews(app.agentRules, all, positions, active, HISTORY_ROW_LIMIT),
                pending = pendingSettingCards(store.openCards(), active),
                positions = positions,
                open = positions.count { it.kind == Kind.REAL && it.closedAt == null && it.pendingUntil == null && !it.unfilled },
                paperToday = active?.let { runCatching { store.paperAnalysesToday(it, now) }.getOrNull() },
                dayStarted =
                    runCatching {
                        store.journal(Int.MAX_VALUE).any {
                            it.contextId == active && it.event == JournalEvent.DAY_START && TradingDay.dayOf(it.at) == TradingDay.dayOf(now)
                        }
                    }.getOrDefault(false),
            )
        }
    }
}

/** Hesap anahtarları: the key of each account, what the accounts hold, and where today's loss is counted from. */
@Composable
private fun KeysPart(
    app: ClaventApp,
    read: OwnRead,
    wallet: WalletRead?,
    refresh: Int,
    onChanged: () -> Unit,
) {
    val settings = app.futuresSettings
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val scope = rememberCoroutineScope()
    val useTestnet by settings.useTestnet.collectAsState()
    val paper = rememberPaperPortfolio(app, read.positions)
    var walletOpen by remember { mutableStateOf(false) }
    var dayStartMessage by remember { mutableStateOf<Int?>(null) }
    val started = read.dayStarted
    val cash = rememberCash()
    Column(verticalArrangement = Arrangement.spacedBy(Space.lg)) {
        Column {
            KeyDoor(FuturesEnv.REAL, settings, app.futures.client, onChanged)
            KeyDoor(FuturesEnv.DEMO, settings, app.futures.client, onChanged)
            PlainDoor(
                stringResource(R.string.vd_wallet),
                (wallet as? WalletRead.Ok)?.let { cash.usd(it.account.marginBalance) } ?: stringResource(R.string.vd_wallet_paper, cash.usd(paper.balance)),
            ) { walletOpen = true }
            PlainLine(
                stringResource(R.string.futures_day_start_status_title),
                stringResource(dayStartMessage ?: if (started) R.string.futures_day_start_today_saved else R.string.futures_day_start_desc),
                action = if (started) null else stringResource(R.string.futures_day_start_now),
                last = true,
                onClick =
                    if (started) {
                        null
                    } else {
                        {
                            scope.launch {
                                val title = context.getString(R.string.futures_confirm_day_start)
                                val confirmed = activity?.let { ConfirmGate.confirm(it, title, context.getString(R.string.futures_confirm_day_start_detail)) } == true
                                if (confirmed) {
                                    val saved = withContext(Dispatchers.IO) { runCatching { app.futures.sync.captureDayStart(userConfirmed = true) }.getOrDefault(false) }
                                    dayStartMessage = if (saved) R.string.futures_day_start_saved else R.string.futures_day_start_failed
                                    onChanged()
                                }
                            }
                        }
                    },
            )
        }
    }
    if (walletOpen) WalletSheet(app, paper, refresh, useTestnet, wallet) { walletOpen = false }
}

/** Benim kurallarım: what the agent changed and may be taken back, what waits for an answer; the whole list on demand. */
@Composable
private fun RulesPart(
    app: ClaventApp,
    read: OwnRead,
    view: OwnView,
    act: OwnActions,
    onChanged: () -> Unit,
) {
    val settings = app.futuresSettings
    val store = app.futures.store
    val client = app.futures.client
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val scope = rememberCoroutineScope()
    val watchlist by settings.watchlist.collectAsState()
    val watchlistAt by settings.watchlistUpdatedAt.collectAsState()
    val scanInterval by settings.scanIntervalMin.collectAsState()

    fun answer(
        card: Card,
        yes: Boolean,
    ) {
        scope.launch {
            val active = withContext(Dispatchers.IO) { client.contextId() }
            when (card) {
                is Card.SettingChange -> if (yes) applySettingCard(card, settings, store, active, activity) else rejectSettingCard(card, settings, store, active)
                is Card.Threshold -> if (yes) approveThresholdFromSettings(card, settings, store, active, activity) else rejectThresholdCard(card, store, active)
                else -> Unit
            }
            onChanged()
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(Space.lg)) {
        MoneyText(stringResource(R.string.futures_agent_banner))
        PendingApprovals(read.pending, onApprove = { answer(it, true) }, onReject = { answer(it, false) })
        HistorySection(read.history) { change ->
            scope.launch {
                withContext(Dispatchers.IO) { app.agentRules.undo(change.id) }
                onChanged()
            }
        }
        Column {
            PlainSwitch(
                stringResource(R.string.futures_scan_enabled),
                pluralStringResource(R.plurals.vd_scan_detail, watchlist.size, watchlist.size, scanInterval),
                view.scanning,
                onChange = act.scan,
            )
            PlainFold(
                stringResource(R.string.futures_watched),
                watchlistAt?.let { stringResource(R.string.futures_watched_updated, timeText(it)) } ?: stringResource(R.string.futures_watched_never),
            ) { WatchedCoins(watchlist) }
            PlainFold(stringResource(R.string.futures_active_rules)) { ActiveRules(view.rules, view.changes) }
            PlainFold(stringResource(R.string.futures_advanced_edit), last = true) {
                Column(verticalArrangement = Arrangement.spacedBy(Space.md)) { AdvancedRules(app, read.paperToday, onChanged) }
            }
        }
    }
}

/** Every rule with its number to type; wider asks for the phone's own lock. */
@Composable
private fun AdvancedRules(
    app: ClaventApp,
    paperToday: Int?,
    onChanged: () -> Unit,
) {
    val settings = app.futuresSettings
    val client = app.futures.client
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val scope = rememberCoroutineScope()
    val rules by settings.rules.collectAsState()
    val paperLimit by settings.paperAnalysisLimit.collectAsState()
    val paperStart by settings.paperStart.collectAsState()
    val watchlist by settings.watchlist.collectAsState()
    val scanInterval by settings.scanIntervalMin.collectAsState()
    var exchangeInfo by remember { mutableStateOf<String?>(null) }
    SubGroup(stringResource(R.string.futures_group_paper)) {
        CardNote(stringResource(R.string.futures_paper_desc))
        paperToday?.let { CardNote(stringResource(R.string.futures_paper_today, it, paperLimit)) }
        Column(Modifier.padding(horizontal = Space.lg, vertical = Space.sm)) {
            NumericSetting(
                title = stringResource(R.string.futures_paper_start),
                value = paperStart,
                onSave = {
                    runCatching { settings.applySetting(FuturesSetting.PAPER_START, it.toString(), SettingsChangeMeta()) }
                },
            )
            NumericSetting(
                title = stringResource(R.string.futures_paper_limit),
                value = paperLimit,
                onSave = {
                    runCatching { settings.applySetting(FuturesSetting.PAPER_ANALYSIS_LIMIT, it.toString(), SettingsChangeMeta()) }
                },
            )
        }
    }

    SubGroup(stringResource(R.string.futures_group_scan)) {
        Column(Modifier.padding(horizontal = Space.lg, vertical = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            NumericSetting(
                title = stringResource(R.string.futures_scan_interval),
                value = scanInterval,
                onSave = {
                    runCatching { settings.applySetting(FuturesSetting.SCAN_INTERVAL_MIN, it.toString(), SettingsChangeMeta()) }
                },
            )
        }
    }

    RULE_GROUPS.forEach { (group, rows) ->
        SubGroup(stringResource(groupTitleRes(group))) {
            rows.forEach { row ->
                when (row) {
                    is RuleRow.Threshold -> {
                        val key = row.key
                        RuleRowFrame(
                            title = stringResource(ruleTitleRes(key)),
                            description = stringResource(ruleDescRes(key)),
                            value = fmtValue(rules.value(key)),
                            default = fmtValue(RuleSet().value(key)),
                            code = key.id,
                        ) {
                            ThresholdEditor(rules.value(key)) { value ->
                                scope.launch {
                                    val old = rules.value(key)
                                    val tighter = if (key.tightenIsLower) value < old else value > old
                                    val confirmed =
                                        tighter || activity?.let {
                                            ConfirmGate.confirm(it, context.getString(R.string.futures_confirm_threshold))
                                        } == true
                                    if (confirmed) {
                                        withContext(Dispatchers.IO) {
                                            settings.setThreshold(key, value, !tighter)
                                        }
                                        onChanged()
                                    }
                                }
                            }
                        }
                    }
                    RuleRow.Leverage ->
                        RuleRowFrame(
                            title = stringResource(R.string.futures_leverage),
                            description = stringResource(R.string.rule_desc_leverage),
                            value = "${rules.leverage}×",
                            default = "${RuleSet().leverage}×",
                        ) {
                            LeverageSetting(
                                value = rules.leverage,
                                max = rules.leverageCeiling,
                                activity = activity,
                                onSave = { value, confirmed -> settings.setLeverage(value, confirmed) },
                            )
                        }
                    RuleRow.MarginMode ->
                        RuleRowFrame(
                            title = stringResource(R.string.futures_margin_mode),
                            description = stringResource(R.string.rule_desc_margin),
                            value =
                                stringResource(
                                    if (rules.marginMode == "cross") {
                                        R.string.futures_margin_cross
                                    } else {
                                        R.string.futures_margin_isolated
                                    },
                                ),
                        ) {
                            MarginModeSetting(
                                value = rules.marginMode,
                                activity = activity,
                                onSave = { value, confirmed -> settings.setMarginMode(value, confirmed) },
                            )
                        }
                    RuleRow.OpenPositions ->
                        RuleRowFrame(
                            title = stringResource(R.string.rule_name_h1),
                            description = stringResource(R.string.rule_desc_open_positions),
                            value = rules.h1OpenPositions.toString(),
                            default = RuleSet().h1OpenPositions.toString(),
                            code = "H1",
                        ) {
                            NumericSetting(
                                title = stringResource(R.string.rule_name_h1),
                                value = rules.h1OpenPositions,
                                max = FuturesCaps.MAX_OPEN_POSITIONS,
                                onSave = { value ->
                                    scope.launch {
                                        val confirmed =
                                            value <= rules.h1OpenPositions ||
                                                activity?.let {
                                                    ConfirmGate.confirm(
                                                        it,
                                                        context.getString(R.string.futures_confirm_threshold),
                                                    )
                                                } == true
                                        if (confirmed) {
                                            withContext(Dispatchers.IO) {
                                                settings.setOpenPositionLimit(value, true)
                                            }
                                            onChanged()
                                        }
                                    }
                                },
                            )
                        }
                    RuleRow.DailyLimit ->
                        RuleRowFrame(
                            title = stringResource(R.string.futures_daily_trade_limit),
                            description = stringResource(R.string.rule_desc_daily),
                            value = rules.r8aTradesPerDay.toString(),
                            default = RuleSet().r8aTradesPerDay.toString(),
                            code = "R8a",
                        ) {
                            NumericSetting(
                                title = stringResource(R.string.futures_daily_trade_limit),
                                value = rules.r8aTradesPerDay,
                                onSave = { value ->
                                    scope.launch {
                                        val confirmed =
                                            value <= rules.r8aTradesPerDay ||
                                                activity?.let {
                                                    ConfirmGate.confirm(
                                                        it,
                                                        context.getString(R.string.futures_confirm_threshold),
                                                    )
                                                } == true
                                        if (confirmed) {
                                            withContext(Dispatchers.IO) {
                                                settings.setDailyTradeLimit(value, true)
                                            }
                                            onChanged()
                                        }
                                    }
                                },
                            )
                        }
                    RuleRow.LossPause ->
                        RuleRowFrame(
                            title = stringResource(R.string.rule_name_r5),
                            description = stringResource(R.string.rule_desc_loss_pause),
                            value =
                                stringResource(
                                    R.string.rule_loss_pause_value,
                                    rules.r5Losses.toString(),
                                    rules.r5PauseHours.toString(),
                                ),
                            default =
                                stringResource(
                                    R.string.rule_loss_pause_value,
                                    RuleSet().r5Losses.toString(),
                                    RuleSet().r5PauseHours.toString(),
                                ),
                            code = "R5",
                        ) {
                            NumericSetting(
                                title = stringResource(R.string.futures_loss_count),
                                value = rules.r5Losses,
                                onSave = { value ->
                                    scope.launch {
                                        val confirmed =
                                            activity?.let {
                                                ConfirmGate.confirm(
                                                    it,
                                                    context.getString(R.string.futures_confirm_threshold),
                                                )
                                            } == true
                                        if (confirmed) {
                                            withContext(Dispatchers.IO) {
                                                settings.setLossLimit(value, rules.r5PauseHours, true)
                                            }
                                            onChanged()
                                        }
                                    }
                                },
                            )
                            NumericSetting(
                                title = stringResource(R.string.futures_pause_hours),
                                value = rules.r5PauseHours,
                                onSave = { value ->
                                    scope.launch {
                                        val confirmed =
                                            activity?.let {
                                                ConfirmGate.confirm(
                                                    it,
                                                    context.getString(R.string.futures_confirm_threshold),
                                                )
                                            } == true
                                        if (confirmed) {
                                            withContext(Dispatchers.IO) {
                                                settings.setLossLimit(rules.r5Losses, value, true)
                                            }
                                            onChanged()
                                        }
                                    }
                                },
                            )
                        }
                }
            }
            if (group == RuleGroup.RISK) {
                GroupRow(
                    stringResource(R.string.futures_exchange_settings),
                    summary =
                        exchangeInfo
                            ?: stringResource(R.string.futures_configured_leverage, rules.leverage),
                    divider = false,
                    onClick = {
                        scope.launch {
                            exchangeInfo =
                                withContext(Dispatchers.IO) {
                                    runCatching {
                                        val dual = client.positionMode()
                                        val config = client.symbolConfig(watchlist.firstOrNull() ?: "BTCUSDT")
                                        val leverage = config.leverage.toString()
                                        context.getString(
                                            R.string.futures_exchange_info,
                                            dual.toString(),
                                            leverage,
                                        )
                                    }.getOrNull()
                                }
                        }
                    },
                ) {
                    Text(
                        stringResource(R.string.futures_refresh),
                        style = MaterialTheme.typography.labelLarge,
                        color = Cp.colors.accentText,
                    )
                }
            }
        }
    }
}

@Composable
internal fun whoLineText(
    change: RuleChange?,
    locale: Locale,
): String =
    when (whoKindOf(change)) {
        WhoKind.AGENT -> stringResource(R.string.rule_by_agent, historyDateText(change!!.at, locale))
        WhoKind.AGENT_APPROVED ->
            stringResource(R.string.futures_rule_by_agent_approved, historyDateText(change!!.at, locale))
        WhoKind.USER -> stringResource(R.string.futures_rule_by_user, historyDateText(change!!.at, locale))
        WhoKind.DEFAULT -> stringResource(R.string.futures_rule_by_default)
    }

/**
 * One rule as a readable row: plain name and current value, one sentence on what it does, its default and code, a
 * pending learned suggestion; tapping opens [editor] below it.
 */
@Composable
private fun RuleRowFrame(
    title: String,
    description: String,
    value: String,
    default: String? = null,
    code: String? = null,
    learned: String? = null,
    onApplyLearned: () -> Unit = {},
    editor: @Composable () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .clickable { open = !open }
            .padding(horizontal = Space.lg, vertical = Space.sm),
        verticalArrangement = Arrangement.spacedBy(Space.xxs),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelPrimary)
            Text(value, style = MaterialTheme.typography.bodyMedium, color = Cp.colors.accentText)
            Chevron(open)
        }
        Text(description, style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
        val meta = listOfNotNull(default?.let { stringResource(R.string.rule_default, it) }, code).joinToString(" · ")
        if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.labelSmall, color = Cp.colors.labelTertiary)
        if (learned != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.rule_learned_hint, learned),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = Cp.colors.success,
                )
                TextButton(onClick = onApplyLearned) { Text(stringResource(R.string.rule_learned_apply)) }
            }
        }
        if (open) {
            Column(Modifier.padding(top = Space.xs), verticalArrangement = Arrangement.spacedBy(Space.sm)) { editor() }
        }
    }
}

@Composable
private fun ThresholdEditor(
    value: Double,
    onSave: (Double) -> Unit,
) {
    var draft by remember { mutableStateOf(fmtValue(value)) }
    LaunchedEffect(value) { draft = fmtValue(value) }
    OutlinedTextField(
        draft,
        { draft = it },
        Modifier.fillMaxWidth(),
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        isError = draft.replace(',', '.').toDoubleOrNull() == null,
    )
    CpButton(stringResource(R.string.dialog_save), { draft.replace(',', '.').toDoubleOrNull()?.let(onSave) }, primary = false)
}

/** One titled card of this page; its rows pad themselves. */
@Composable
internal fun SubGroup(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) = Group(title, content = content)

@Composable
private fun Chevron(open: Boolean) {
    Icon(
        if (open) CpIcons.ChevronDown else CpIcons.ChevronRight,
        null,
        Modifier.size(18.dp),
        tint = Cp.colors.labelTertiary,
    )
}

@Composable
private fun LeverageSetting(
    value: Int,
    max: Int,
    activity: ComponentActivity?,
    onSave: (Int, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var draft by remember(value) { mutableStateOf(value.toString()) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Text(stringResource(R.string.futures_leverage), style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(
            draft,
            { draft = it },
            Modifier.fillMaxWidth(),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            isError = draft.toIntOrNull() !in 1..max,
        )
        CpButton(
            stringResource(R.string.dialog_save),
            onClick = {
                val parsed = draft.toIntOrNull()?.takeIf { it in 1..max } ?: return@CpButton
                scope.launch {
                    val confirmed =
                        parsed <= value ||
                            activity?.let { ConfirmGate.confirm(it, context.getString(R.string.futures_confirm_threshold)) } == true
                    if (confirmed) withContext(Dispatchers.IO) { onSave(parsed, true) }
                }
            },
            primary = false,
        )
    }
}

@Composable
private fun MarginModeSetting(
    value: String,
    activity: ComponentActivity?,
    onSave: (String, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Text(stringResource(R.string.futures_margin_mode), style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            listOf("cross", "isolated").forEach { mode ->
                CpFilterChip(
                    selected = value == mode,
                    onClick = {
                        scope.launch {
                            val confirmed =
                                activity?.let {
                                    ConfirmGate.confirm(it, context.getString(R.string.futures_confirm_threshold))
                                } == true
                            if (confirmed) withContext(Dispatchers.IO) { onSave(mode, true) }
                        }
                    },
                    label = stringResource(if (mode == "cross") R.string.futures_margin_cross else R.string.futures_margin_isolated),
                )
            }
        }
    }
}

@Composable
private fun NumericSetting(
    title: String,
    value: Int,
    max: Int = Int.MAX_VALUE,
    onSave: (Int) -> Unit,
) {
    var draft by remember(value) { mutableStateOf(value.toString()) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Text(title, style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(
            draft,
            { draft = it },
            Modifier.fillMaxWidth(),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            isError = draft.toIntOrNull()?.let { it !in 1..max } != false,
        )
        CpButton(stringResource(R.string.dialog_save), { draft.toIntOrNull()?.takeIf { it in 1..max }?.let(onSave) }, primary = false)
    }
}

/** Where the user turns on a permission or edits the IP list; the app cannot change Binance key settings itself. */
internal fun apiManagementUrl(env: FuturesEnv): String =
    when (env) {
        FuturesEnv.REAL -> "https://www.binance.com/en/my/settings/api-management"
        FuturesEnv.DEMO -> "https://demo.binance.com/en/my/settings/api-management"
    }

/** "Open on Binance" shows when the user has something to fix there. */
internal fun needsBinancePage(status: KeyStatus): Boolean = status.check != KeyCheck.Ok || status.ipRestricted

/** Why the Demo to Real switch stopped at device confirmation (codes from BiometricPrompt or [ConfirmGate]). */
internal fun confirmFailureText(code: Int): Int =
    when (code) {
        ConfirmGate.TIMEOUT -> R.string.futures_confirm_timeout
        ConfirmGate.NO_ACTIVITY, ConfirmGate.PROMPT_FAILED -> R.string.futures_confirm_unavailable
        11, 12, 14 -> R.string.futures_confirm_no_lock
        5, 10, 13 -> R.string.futures_confirm_cancelled
        else -> R.string.futures_confirm_failed
    }

/** What a check says: Binance's own refusal code when there is one, so a bad signature is not called a bad key. */
internal fun keyCheckText(status: KeyStatus): Int =
    when (status.rejectCode) {
        -1022 -> R.string.futures_key_bad_signature
        -2015, -2014, -2008 -> R.string.futures_key_not_accepted
        else -> verificationText(status.check)
    }

private fun verificationText(check: KeyCheck): Int =
    when (check) {
        KeyCheck.Ok -> R.string.futures_key_ok
        KeyCheck.WithdrawEnabled -> R.string.futures_key_withdraw
        KeyCheck.FuturesDisabled -> R.string.futures_key_futures_disabled
        KeyCheck.Invalid -> R.string.futures_key_invalid
        KeyCheck.SkippedOnTestnet -> R.string.futures_key_testnet
    }
