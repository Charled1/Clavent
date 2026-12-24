package dev.clavent.ui.futures

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyText
import dev.clavent.futures.AccountState
import dev.clavent.futures.Position
import dev.clavent.futures.WalletRead
import dev.clavent.ui.settings.PlainDoor
import dev.clavent.ui.settings.PlainFold
import dev.clavent.ui.settings.PlainLine
import dev.clavent.ui.settings.PlainSwitch
import dev.clavent.ui.settings.SettingsPart
import dev.clavent.futures.BinanceFutures
import dev.clavent.futures.Card
import dev.clavent.futures.FuturesCaps
import dev.clavent.futures.FuturesEnv
import dev.clavent.futures.FuturesSetting
import dev.clavent.futures.FuturesSettings
import dev.clavent.futures.FuturesStore
import dev.clavent.futures.JournalEvent
import dev.clavent.futures.JournalLine
import dev.clavent.futures.KeyStatus
import dev.clavent.futures.Kind
import dev.clavent.futures.SecretShape
import dev.clavent.futures.SettingsChangeMeta
import dev.clavent.futures.TradingDay
import dev.clavent.futures.secretShape
import dev.clavent.futures.KeyCheck
import dev.clavent.futures.RuleChange
import dev.clavent.futures.RuleKey
import dev.clavent.futures.RuleSet
import dev.clavent.ui.theme.CardNote
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpFilterChip
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Group
import dev.clavent.ui.theme.GroupCard
import dev.clavent.ui.theme.GroupRow
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.RowText
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.Tag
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
        GroupCard { KeyEditor(FuturesEnv.REAL, settings, app.futures.client, onChanged) }
        GroupCard {
            KeyEditor(FuturesEnv.DEMO, settings, app.futures.client, onChanged)
            CardNote(stringResource(R.string.futures_demo_desc))
        }
        Column {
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
    if (walletOpen) WalletCard(app, paper, refresh, useTestnet, wallet) { walletOpen = false }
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

/** ADR-0075: confirm a learned threshold card from Settings — loosening prompts inside the shared path,
 * tightening prompts here once, so every approval passes device confirmation exactly once. */
private suspend fun approveThresholdFromSettings(
    card: Card.Threshold,
    settings: FuturesSettings,
    store: FuturesStore,
    activeContext: String?,
    activity: ComponentActivity?,
): Boolean {
    val loosening = card.contextId == activeContext && loosens(card, settings.rules.value.value(card.key))
    val confirmed =
        card.contextId == activeContext &&
            (
                loosening ||
                    activity?.let {
                        ConfirmGate.confirm(it, it.getString(R.string.futures_confirm_setting_change))
                    } == true
                )
    val applied =
        if (!confirmed || activity == null) {
            false
        } else {
            applyThresholdCard(card, settings, store, activeContext, activity, activity)
        }
    return applied
}

/** Rejects a learned threshold card from Settings the same way the Futures screen does (no re-offer). */
private suspend fun rejectThresholdCard(
    card: Card.Threshold,
    store: FuturesStore,
    activeContext: String?,
) {
    if (card.contextId != activeContext) return
    withContext(Dispatchers.IO) {
        store.resolveCard(card.id, false)
        store.appendJournal(
            JournalLine(
                "rejected-${card.id}",
                System.currentTimeMillis(),
                JournalEvent.SYSTEM,
                Kind.REAL,
                "card-rejected:$activeContext:threshold:${card.key.name}",
                contextId = activeContext,
            ),
        )
    }
}

/** Proposals waiting for the user's approval; the whole block is hidden when nothing waits. */
@Composable
private fun PendingApprovals(
    cards: List<Card>,
    onApprove: (Card) -> Unit,
    onReject: (Card) -> Unit,
) {
    if (cards.isEmpty()) return
    SubGroup(stringResource(R.string.futures_pending_title, cards.size)) {
        Column(
            Modifier.padding(horizontal = Space.lg, vertical = Space.xs),
            verticalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            cards.forEach { card -> PendingCardRow(card, onApprove, onReject) }
        }
    }
}

private data class PendingTexts(
    val title: String,
    val values: String,
    val reason: String?,
    val evidence: String,
)

@Composable
private fun pendingCardTexts(
    card: Card,
    context: Context,
    locale: Locale,
): PendingTexts =
    when (card) {
        is Card.SettingChange ->
            PendingTexts(
                title = context.getString(settingTitleRes(card.setting)),
                values =
                    settingValueText(context, card.setting, card.oldValue) + " → " +
                        settingValueText(context, card.setting, card.newValue),
                reason = card.reason.ifBlank { null },
                evidence = settingEvidenceText(card, locale),
            )
        is Card.Threshold -> {
            val setting = FuturesSetting.fromRuleKey(card.key)
            PendingTexts(
                title = context.getString(ruleTitleRes(card.key)),
                values =
                    ruleValueText(setting, FuturesSetting.canonicalNumber(card.old), locale) + " → " +
                        ruleValueText(setting, FuturesSetting.canonicalNumber(card.new), locale),
                reason = thresholdCardStats(context, card),
                evidence = stringResource(R.string.futures_evidence_experiment, card.exp.trades),
            )
        }
        else -> PendingTexts("", "", null, "")
    }

@Composable
private fun PendingCardButtons(
    card: Card,
    onApprove: (Card) -> Unit,
    onReject: (Card) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        CpButton(stringResource(R.string.futures_reject), { onReject(card) }, Modifier.weight(1f), primary = false)
        CpButton(stringResource(R.string.futures_approve), { onApprove(card) }, Modifier.weight(1f), icon = CpIcons.Fingerprint)
    }
}

@Composable
private fun PendingCardRow(
    card: Card,
    onApprove: (Card) -> Unit,
    onReject: (Card) -> Unit,
) {
    val context = LocalContext.current
    val locale = context.resources.configuration.locales[0]
    val texts = pendingCardTexts(card, context, locale)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(Radius.md)
            .background(Cp.colors.bgModule)
            .padding(Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Text(texts.title, style = MaterialTheme.typography.titleSmall, color = Cp.colors.labelPrimary)
        Text(texts.values, style = MaterialTheme.typography.titleLarge, color = Cp.colors.labelPrimary)
        texts.reason?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
        }
        Tag(texts.evidence, tone = Cp.colors.accentText)
        PendingCardButtons(card, onApprove, onReject)
    }
}

@Composable
private fun settingEvidenceText(
    card: Card.SettingChange,
    locale: Locale,
): String {
    val from = card.evidenceFrom
    val to = card.evidenceTo
    return if (from != null && to != null) {
        stringResource(
            R.string.futures_evidence_chip,
            card.evidenceTrades,
            evidenceDateText(from, locale) + " – " + evidenceDateText(to, locale),
        )
    } else {
        stringResource(R.string.futures_evidence_trades, card.evidenceTrades)
    }
}

private data class ActiveRuleTexts(
    val name: String,
    val value: String,
    val who: String,
)

@Composable
private fun activeRuleTexts(
    row: RuleRow,
    rules: RuleSet,
    changes: List<RuleChange>,
    context: Context,
    locale: Locale,
): ActiveRuleTexts =
    when (row) {
        is RuleRow.Threshold -> {
            val setting = FuturesSetting.fromRuleKey(row.key)
            val raw = FuturesSetting.canonicalNumber(rules.value(row.key))
            ActiveRuleTexts(
                context.getString(activeRuleNameRes(row.key)),
                ruleValueText(setting, raw, locale),
                whoLineText(setting, raw, changes, locale),
            )
        }
        RuleRow.Leverage -> {
            val raw = rules.leverage.toString()
            ActiveRuleTexts(
                context.getString(R.string.futures_leverage),
                ruleValueText(FuturesSetting.LEVERAGE, raw, locale),
                whoLineText(FuturesSetting.LEVERAGE, raw, changes, locale),
            )
        }
        RuleRow.MarginMode -> {
            val raw = rules.marginMode
            ActiveRuleTexts(
                context.getString(R.string.futures_margin_mode),
                settingValueText(context, FuturesSetting.MARGIN_MODE, raw),
                whoLineText(FuturesSetting.MARGIN_MODE, raw, changes, locale),
            )
        }
        RuleRow.OpenPositions -> {
            val raw = rules.h1OpenPositions.toString()
            ActiveRuleTexts(
                context.getString(R.string.rule_name_h1),
                ruleValueText(FuturesSetting.OPEN_POSITION_LIMIT, raw, locale),
                whoLineText(FuturesSetting.OPEN_POSITION_LIMIT, raw, changes, locale),
            )
        }
        RuleRow.DailyLimit -> {
            val raw = rules.r8aTradesPerDay.toString()
            ActiveRuleTexts(
                context.getString(R.string.futures_daily_trade_limit),
                ruleValueText(FuturesSetting.DAILY_TRADE_LIMIT, raw, locale),
                whoLineText(FuturesSetting.DAILY_TRADE_LIMIT, raw, changes, locale),
            )
        }
        RuleRow.LossPause -> {
            val latest =
                listOfNotNull(
                    lastChangeFor(FuturesSetting.LOSS_COUNT, rules.r5Losses.toString(), changes),
                    lastChangeFor(FuturesSetting.LOSS_PAUSE_HOURS, rules.r5PauseHours.toString(), changes),
                ).maxByOrNull { it.at }
            ActiveRuleTexts(
                context.getString(R.string.rule_name_r5),
                context.getString(
                    R.string.rule_loss_pause_value,
                    rules.r5Losses.toString(),
                    rules.r5PauseHours.toString(),
                ),
                whoLineText(latest, locale),
            )
        }
    }

/** Read-only active rules under the four questions, each with who last set it (ADR-0075). */
@Composable
private fun ActiveRules(
    rules: RuleSet,
    changes: List<RuleChange>,
) {
    val context = LocalContext.current
    val locale = context.resources.configuration.locales[0]
    Column {
        RULE_GROUPS.forEach { (group, rows) ->
            Text(
                stringResource(groupShortTitleRes(group)),
                Modifier.padding(start = Space.lg, top = Space.md, bottom = Space.xxs),
                style = MaterialTheme.typography.labelMedium,
                color = Cp.colors.labelTertiary,
            )
            rows.forEach { row ->
                val texts = activeRuleTexts(row, rules, changes, context, locale)
                ActiveRuleRow(texts.name, texts.value, texts.who)
            }
        }
    }
}

@Composable
private fun ActiveRuleRow(
    name: String,
    value: String,
    who: String,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        RowText(name, who, Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.titleSmall, color = Cp.colors.accentText)
    }
}

@Composable
private fun whoLineText(
    setting: FuturesSetting,
    currentRaw: String,
    changes: List<RuleChange>,
    locale: Locale,
): String = whoLineText(lastChangeFor(setting, currentRaw, changes), locale)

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

private fun groupShortTitleRes(group: RuleGroup): Int =
    when (group) {
        RuleGroup.ENTRY -> R.string.rule_group_entry_short
        RuleGroup.STOP_TARGET -> R.string.rule_group_stop_target_short
        RuleGroup.RISK -> R.string.rule_group_risk_short
        RuleGroup.LIMITS -> R.string.rule_group_limits_short
    }

private fun activeRuleNameRes(key: RuleKey): Int =
    when (key) {
        RuleKey.R9_BREAKEVEN_ROI, RuleKey.R9_BREAKEVEN_PRICE_PCT, RuleKey.R9_PARTIAL_ROI -> ruleTitleRes(key)
        else -> ruleNameRes(key.id) ?: ruleTitleRes(key)
    }

/** The hard caps that already exist in code; neither the agent nor an approved card may exceed them. */
@Composable
private fun FixedLimits() {
    val locale = LocalContext.current.resources.configuration.locales[0]
    val rows =
        listOf(
            stringResource(R.string.futures_cap_leverage, FuturesCaps.MAX_LEVERAGE),
            stringResource(R.string.futures_cap_r2, ruleValueText(FuturesSetting.R2, "100", locale)),
            stringResource(
                R.string.futures_cap_h3,
                percentText(FuturesCaps.MAX_H3_MARGIN_PCT, locale),
            ),
            stringResource(
                R.string.futures_cap_h4,
                percentText(FuturesCaps.MAX_H4_DAILY_LOSS_PCT, locale),
            ),
            stringResource(R.string.futures_cap_margin_modes),
            stringResource(R.string.futures_cap_floors),
            stringResource(R.string.futures_cap_real_order_approval),
        )
    PlainFold(stringResource(R.string.futures_fixed_limits), last = true) { rows.forEach { text -> FixedCapRow(text) } }
}

@Composable
private fun FixedCapRow(text: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Space.lg, vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        Icon(CpIcons.Lock, null, Modifier.size(18.dp), tint = Cp.colors.labelSecondary)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelPrimary)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WatchedCoins(watchlist: List<String>) {
    FlowRow(
        Modifier.padding(horizontal = Space.lg, vertical = Space.sm),
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        watchlist.forEach { symbol -> Tag(symbol.removeSuffix("USDT")) }
    }
}

/** The newest decisions with their reason, their result so far and a one-tap way back (ADR-0079). */
@Composable
private fun HistorySection(
    changes: List<RuleChangeView>,
    onUndo: (RuleChange) -> Unit,
) {
    Group(stringResource(R.string.rule_history_title), footer = stringResource(R.string.rule_history_note)) {
        if (changes.isEmpty()) {
            CardNote(stringResource(R.string.futures_history_empty))
        } else {
            changes.forEach { view -> RuleChangeRow(view) { onUndo(view.change) } }
        }
    }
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
private fun SubGroup(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) = Group(title, content = content)

@Composable
private fun Chevron(open: Boolean) {
    androidx.compose.material3.Icon(
        if (open) CpIcons.ChevronDown else CpIcons.ChevronRight,
        null,
        Modifier.size(18.dp),
        tint = Cp.colors.labelTertiary,
    )
}

private fun timeText(at: Long): String =
    java.time.Instant.ofEpochMilli(at).atZone(dev.clavent.futures.TradingDay.ZONE)
        .format(java.time.format.DateTimeFormatter.ofPattern("dd.MM HH:mm"))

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

@Composable
private fun RowActions(
    save: () -> Unit,
    verify: () -> Unit,
    busy: Boolean,
) {
    androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        CpButton(stringResource(R.string.futures_save_key), onClick = save, enabled = !busy)
        CpButton(stringResource(R.string.futures_verify_key), onClick = verify, enabled = !busy, primary = false)
    }
}

private const val HISTORY_ROW_LIMIT = 20
internal const val REAL_URL = "https://fapi.binance.com"
internal const val DEMO_URL = "https://demo-fapi.binance.com"

/** Where the user turns on a permission or edits the IP list; the app cannot change Binance key settings itself. */
internal fun apiManagementUrl(env: FuturesEnv): String =
    when (env) {
        FuturesEnv.REAL -> "https://www.binance.com/en/my/settings/api-management"
        FuturesEnv.DEMO -> "https://demo.binance.com/en/my/settings/api-management"
    }

/** "Open on Binance" shows when the user has something to fix there. */
internal fun needsBinancePage(status: KeyStatus): Boolean = status.check != KeyCheck.Ok || status.ipRestricted

/** One environment's key: saved state, fields, Check, and the Binance page when a permission or the IP list needs fixing. */
@Composable
private fun KeyEditor(
    env: FuturesEnv,
    settings: FuturesSettings,
    client: BinanceFutures,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var apiKey by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<KeyStatus?>(null) }
    var message by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(settings.hasCredentials(env)) }
    var askDelete by remember { mutableStateOf(false) }
    GroupRow(
        stringResource(if (env == FuturesEnv.REAL) R.string.futures_keys else R.string.futures_demo_keys),
        summary =
            message?.let { stringResource(it) }
                ?: stringResource(if (saved) R.string.futures_key_status_saved else R.string.futures_key_status_none),
        onClick = { open = !open },
    ) { Chevron(open) }
    if (!open) return
    if (askDelete) {
        AlertDialog(
            onDismissRequest = { askDelete = false },
            text = { Text(stringResource(R.string.futures_key_delete_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    askDelete = false
                    scope.launch {
                        withContext(Dispatchers.IO) { settings.clearKey(env) }
                        saved = false
                        status = null
                        message = R.string.futures_key_deleted
                        onChanged()
                    }
                }) { Text(stringResource(R.string.futures_key_delete)) }
            },
            dismissButton = { TextButton(onClick = { askDelete = false }) { Text(stringResource(R.string.futures_cancel)) } },
        )
    }
    Column(Modifier.padding(horizontal = Space.lg, vertical = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        if (saved) {
            Text(stringResource(R.string.futures_key_replace_hint), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
        }
        OutlinedTextField(
            apiKey,
            { apiKey = it },
            Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(R.string.futures_api_key)) },
            placeholder = { Text(stringResource(R.string.futures_api_key_hint)) },
            visualTransformation = PasswordVisualTransformation(),
        )
        OutlinedTextField(
            secret,
            { secret = it },
            Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(R.string.futures_secret)) },
            placeholder = { Text(stringResource(R.string.futures_secret_hint)) },
            visualTransformation = PasswordVisualTransformation(),
        )
        RowActions(
            save = {
                scope.launch {
                    val shape = secretShape(secret)
                    val ok = withContext(Dispatchers.IO) { runCatching { settings.setKey(env, apiKey, secret) }.isSuccess }
                    if (ok) {
                        apiKey = ""
                        secret = ""
                        saved = true
                        status = null
                        onChanged()
                        // Saved either way; a secret that is not HMAC fails every request with -1022, so say so now.
                        message =
                            when (shape) {
                                SecretShape.HMAC -> null
                                SecretShape.PRIVATE_KEY -> R.string.futures_secret_pem
                                SecretShape.OTHER -> R.string.futures_secret_not_hmac
                            }
                    } else {
                        message = R.string.futures_key_invalid
                    }
                }
            },
            verify = {
                val creds = settings.credentials(env)
                if (creds == null) {
                    status = null
                    message = R.string.futures_key_status_none
                    return@RowActions
                }
                busy = true
                scope.launch {
                    val result =
                        withContext(Dispatchers.IO) {
                            runCatching { client.keyStatus(if (env == FuturesEnv.REAL) REAL_URL else DEMO_URL, creds) }
                                .getOrNull()
                        }
                    status = result
                    message = result?.let(::keyCheckText) ?: R.string.futures_key_check_failed
                    busy = false
                }
            },
            busy = busy,
        )
        KeyResultLine(message, ok = message == R.string.futures_key_ok || message == R.string.futures_key_deleted)
        if (saved) {
            TextButton(onClick = { askDelete = true }, enabled = !busy) {
                Text(stringResource(R.string.futures_key_delete), color = Cp.colors.error)
            }
        }
        status?.takeIf { it.ipRestricted }?.let {
            Text(stringResource(R.string.futures_key_ip_locked), style = MaterialTheme.typography.bodySmall, color = Cp.colors.warn)
        }
        status?.takeIf(::needsBinancePage)?.let {
            TextButton(
                onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(apiManagementUrl(env))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                },
            ) { Text(stringResource(R.string.futures_open_binance)) }
            Text(stringResource(R.string.futures_open_binance_hint), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
        }
    }
}


/** The check's result right under Save / Check, where the user is looking (it showed only on the collapsed row). */
@Composable
private fun KeyResultLine(
    message: Int?,
    ok: Boolean,
) {
    message ?: return
    Text(stringResource(message), style = MaterialTheme.typography.bodyMedium, color = if (ok) Cp.colors.labelPrimary else Cp.colors.error)
}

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
