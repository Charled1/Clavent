package dev.clavent.ui.futures

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyPage
import dev.clavent.budget.ui.askAssistant
import dev.clavent.chat.AndroidNetworkProbe
import dev.clavent.diag.DiagLog
import dev.clavent.futures.AccountState
import dev.clavent.futures.ActionBinding
import dev.clavent.futures.Candle
import dev.clavent.futures.Card
import dev.clavent.futures.Cockpit
import dev.clavent.futures.ExecutionLab
import dev.clavent.futures.FeedItem
import dev.clavent.futures.FuturesEnv
import dev.clavent.futures.JournalLine
import dev.clavent.futures.KeyAlert
import dev.clavent.futures.Kind
import dev.clavent.futures.LearnedRule
import dev.clavent.futures.Lesson
import dev.clavent.futures.MarkPricePoller
import dev.clavent.futures.Moves
import dev.clavent.futures.Position
import dev.clavent.futures.Proposal
import dev.clavent.futures.ProposalStatus
import dev.clavent.futures.SameBet
import dev.clavent.futures.ScanCoin
import dev.clavent.futures.SignalPair
import dev.clavent.futures.StrategyWorkshop
import dev.clavent.futures.Timeframe
import dev.clavent.futures.TopSymbolsRefresher
import dev.clavent.futures.TradingDay
import dev.clavent.futures.WalletRead
import dev.clavent.futures.activeSymbols
import dev.clavent.futures.copyIp
import dev.clavent.futures.futuresFeed
import dev.clavent.futures.futuresStatus
import dev.clavent.futures.noticeText
import dev.clavent.futures.offlineBannerVisible
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.pageGround
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.format.DateTimeFormatter

/** Vadeli: four tabs the user watches and the pages behind them; the agent does the work (ADR-0103). */
@Composable
fun FuturesScreen(
    app: ClaventApp,
    onBack: () -> Unit,
    initialProposalId: String? = null,
    initialStrategyId: String? = null,
    onStrategyShown: () -> Unit = {},
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val scope = rememberCoroutineScope()
    val settings = app.futuresSettings
    val scanEnabled by settings.scanEnabled.collectAsState()
    val useTestnet by settings.useTestnet.collectAsState()
    val watchlist by settings.watchlist.collectAsState()
    val rules by settings.rules.collectAsState()
    val autoEntry by settings.autoEntryContext.collectAsState()
    val portfolio by settings.paperResetAt.collectAsState()
    val scanInterval by settings.scanIntervalMin.collectAsState()
    // What the background saves while this screen is open shows at once, not only after leaving and coming back.
    val storeChanges by app.futures.store.changes.collectAsState()
    val keyAlert by app.futuresDesk.keyHealth.alert.collectAsState()
    val scanPause by app.futures.scanPause.collectAsState()

    var tab by rememberSaveable { mutableIntStateOf(0) }
    // The pages opened over the tabs, the top one last.
    var pages by rememberSaveable { mutableStateOf(listOf<String>()) }
    var refresh by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var coin by remember { mutableStateOf<ScanCoin?>(null) }
    var forgetting by remember { mutableStateOf<Lesson?>(null) }
    var shownStrategy by rememberSaveable { mutableStateOf<String?>(null) }
    var chartTimeframe by rememberSaveable { mutableStateOf(Timeframe.H1) }
    var lessonHighlight by remember { mutableStateOf<String?>(null) }

    fun open(page: String) {
        message = null
        if (pages.lastOrNull() != page) pages = pages + page
    }

    fun back() {
        message = null
        pages = pages.dropLast(1)
    }

    // A tapped notice opens its page once, also when this screen is already showing something else.
    var shownProposal by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(initialProposalId) {
        if (initialProposalId == null || initialProposalId == shownProposal) return@LaunchedEffect
        shownProposal = initialProposalId
        open(VadeliRoute.WHY + initialProposalId)
    }
    LaunchedEffect(initialStrategyId) {
        if (initialStrategyId == null) return@LaunchedEffect
        shownStrategy = initialStrategyId
        open(VadeliRoute.STRATEGIES)
        onStrategyShown()
    }

    ProtectWhileVisible()

    // Kept across reloads so its retry backoff holds after an empty or failed fetch.
    val topSymbols =
        remember { TopSymbolsRefresher({ app.futures.client.topUsdtPerpetuals() }, settings, System::currentTimeMillis) }
    var stored by remember { mutableStateOf<Stored?>(null) }
    var account by remember(useTestnet) { mutableStateOf<AccountState?>(null) }
    var syncFailed by remember { mutableStateOf(false) }
    var lastSyncedAt by remember { mutableStateOf<Long?>(null) }
    // One batched mark-price fetch per tick feeds every row.
    val markPoller = remember { MarkPricePoller(fetch = { symbols -> app.futures.client.markPrices(symbols) }) }
    WhileStartedEffect(refresh, storeChanges, useTestnet) {
        // A burst of store writes (one scan tick) collapses into a single reload instead of one per write.
        if (stored != null) delay(RELOAD_DEBOUNCE_MS)
        // The stored rows show first; waiting on the network sync used to leave the screen empty for seconds (Orion t9).
        stored = withContext(Dispatchers.IO) { Stored.read(app) }
        withContext(Dispatchers.IO) {
            // Opening the screen also keeps the automatic Top 20 fresh (no-op when under an hour old).
            topSymbols.refreshIfStale()
            try {
                val synced = app.futures.sync.sync()
                account = synced
                lastSyncedAt = app.futures.clock()
                syncFailed = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                syncFailed = true
            }
        }
        stored = withContext(Dispatchers.IO) { Stored.read(app) }
    }

    val positions = stored?.positions.orEmpty()
    // A proposal whose order attempt ended here hides before the reload confirms the new state.
    val handled = remember { mutableStateListOf<String>() }
    val proposals = stored?.proposals.orEmpty().filterNot { it.status == ProposalStatus.OPEN && it.id in handled }
    val active = remember(positions, proposals) { activeSymbols(proposals, positions) }
    WhileStartedEffect(active) {
        while (active.isNotEmpty()) {
            withContext(Dispatchers.IO) { markPoller.tickOnce(active) }
            delay(markPoller.nextDelayMs())
        }
    }
    val marks by markPoller.state.collectAsState()
    var now by remember { mutableLongStateOf(app.futures.clock()) }
    WhileStartedEffect(Unit) {
        while (true) {
            now = app.futures.clock()
            delay(CLOCK_MS)
        }
    }
    // The watcher fills or ends a waiting entry in the background; the screen reloads when it does.
    val pendingIds = proposals.filter { it.status == ProposalStatus.PENDING }.map { it.id }
    WhileStartedEffect(pendingIds) {
        while (pendingIds.isNotEmpty()) {
            delay(3_000)
            val changed = withContext(Dispatchers.IO) { pendingIds.any { app.futures.store.proposal(it)?.status != ProposalStatus.PENDING } }
            if (changed) {
                refresh += 1
                break
            }
        }
    }

    val journal = stored?.journal.orEmpty()
    val scans = remember(journal) { futuresFeed(emptyList(), emptyList(), journal, null, limit = 200).filterIsInstance<FeedItem.Scan>() }
    val env = if (useTestnet) FuturesEnv.DEMO else FuturesEnv.REAL
    val page = pages.lastOrNull()
    val connected = remember(env, refresh, storeChanges, page) { settings.hasCredentials(env) }
    val otherKey = remember(env, refresh, storeChanges, page) { settings.hasCredentials(if (useTestnet) FuturesEnv.REAL else FuturesEnv.DEMO) }
    val view =
        remember(now, account, connected, otherKey, rules, positions, proposals, marks, scans, autoEntry, scanEnabled, portfolio) {
            VadeliView(
                now = maxOf(now, marks.updatedAt ?: 0L),
                account = account,
                connected = connected,
                otherKey = otherKey,
                demo = useTestnet,
                rules = rules,
                positions = positions,
                proposals = proposals,
                marks = marks.prices,
                scans = scans,
                auto = autoEntry != null && autoEntry == stored?.contextId,
                scanning = scanEnabled,
                portfolio = portfolio,
            )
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

    // The lock is taken before the prompt: HyperOS opens it late, and a second tap used to open a second prompt and order.
    fun approve(proposal: Proposal) {
        if (proposal.id in handled) return
        once {
            // Confirm what is stored now, not the page's copy from the last reload.
            val current = withContext(Dispatchers.IO) { app.futures.store.proposal(proposal.id) }
            if (current == null || current.status != ProposalStatus.OPEN || app.futures.clock() >= current.expiresAt) {
                message = goneMessage(context, current)
                return@once
            }
            val tap =
                activity?.let {
                    ConfirmGate.tap(it, current.id, proposalSummary(context, current, useTestnet, rules.inForce().leverage), ActionBinding.proposal(current))
                } ?: return@once
            message = context.getString(R.string.futures_checking)
            val result = withContext(Dispatchers.IO) { app.futures.executor.execute(tap) }
            // The attempt is over: the card goes now, not after the reload (which waits on Binance).
            handled += proposal.id
            app.futures.onProposalSettled(proposal.id)
            app.futuresDesk.watchPendingEntries()
            message = execMessage(context, result)
        }
    }

    val act =
        VadeliActions(
            open = ::open,
            approve = ::approve,
            skip = { p ->
                once {
                    val current =
                        withContext(Dispatchers.IO) {
                            // Only what still waits for an answer: the page's copy may be older than an order placed for it.
                            app.futures.store.proposal(p.id)?.also {
                                if (it.status == ProposalStatus.OPEN) app.futures.store.saveProposal(it.copy(status = ProposalStatus.SKIPPED))
                            }
                        }
                    if (current?.status == ProposalStatus.OPEN) app.futures.onProposalSettled(p.id) else message = goneMessage(context, current)
                }
            },
            withdraw = { p -> once { message = execMessage(context, withContext(Dispatchers.IO) { app.futures.executor.cancelPending(p.id) }) } },
            close = { p ->
                once {
                    val tap =
                        activity?.let { ConfirmGate.tap(it, p.id, closeSummary(context, p, useTestnet), ActionBinding.close(p.id)) } ?: return@once
                    message = execMessage(context, withContext(Dispatchers.IO) { app.futures.executor.closePosition(tap, p.id) })
                }
            },
            coin = { coin = it },
            ask = { askAssistant(context, it) },
            otherAccount = {
                once {
                    if (useTestnet) {
                        message = context.getString(R.string.futures_switch_checking)
                        message = switchToReal(context, activity, settings, app.futures.client)
                    } else {
                        settings.setUseTestnet(true, false)
                    }
                }
            },
        )

    val strategies = rememberStrategyBoard(app)
    val paper = rememberPaperPortfolio(app, positions)
    BackHandler(enabled = page != null && page != VadeliRoute.STRATEGIES) { back() }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f)) {
            when {
                page == null ->
                    Tabs(tab, { tab = it }, onBack, { open(VadeliRoute.OWN) }) {
                        keyAlert?.let { KeyAlertBanner(it) }
                        StaleDataBanner(markPoller, syncFailed, lastSyncedAt)
                        if (tab == 0) {
                            CockpitStatus(
                                scanEnabled,
                                scans.maxOfOrNull { it.at },
                                scanInterval,
                                { app.futures.clock() },
                                stored?.let { futuresStatus(useTestnet, account?.tradesToday, rules.r8aTradesPerDay, it.positions) }?.copy(paperOpen = paper.open),
                                scanPause,
                            )
                        }
                        Column(
                            Modifier.weight(1f).fillMaxWidth().verticalScroll(key(tab) { rememberScrollState() })
                                .padding(horizontal = Space.page).padding(bottom = Space.xxl),
                        ) {
                            when (tab) {
                                0 ->
                                    if (stored != null) {
                                        TodayPage(view, act, paper) {
                                            stored?.card?.let { card ->
                                                AgentCard(
                                                    card,
                                                    loosening = card is Card.Threshold && loosens(card, rules.value(card.key)),
                                                    onAccept = { once { message = acceptCard(app, activity, card, context, useTestnet)?.let { execMessage(context, it) } } },
                                                    onReject = { once { rejectCard(app, card) } },
                                                )
                                            }
                                            if (paper.exhausted) PaperExhausted(app)
                                        }
                                    }
                                1 -> {
                                    val workshop by app.futuresDesk.strategyWorkshop.state.collectAsState()
                                    LabPage(
                                        strategies,
                                        rememberPairs(app, storeChanges),
                                        workshop is StrategyWorkshop.State.Working,
                                        onStrategies = {
                                            shownStrategy = it
                                            open(VadeliRoute.STRATEGIES)
                                        },
                                        onSearch = app.futuresDesk::searchStrategy,
                                    )
                                }
                                2 ->
                                    rememberLearned(app, storeChanges, refresh)?.let { learned ->
                                        LearnedPage(
                                            learned,
                                            LearnedActions(
                                                undo = { change -> once { withContext(Dispatchers.IO) { app.agentRules.undo(change.id) } } },
                                                forgetLesson = { forgetting = it },
                                                forgetRule = { rule -> once { message = deleteLearnedRule(app, activity, rule, context) } },
                                                tables = {
                                                    lessonHighlight = null
                                                    open(VadeliRoute.TABLES)
                                                },
                                            ),
                                        )
                                    }
                                else ->
                                    ReportPage(rememberDailyReports(app), positions, now, { open(VadeliRoute.FULL_REPORT) }) { day ->
                                        askAssistant(context, context.getString(R.string.daily_ask_prompt, day))
                                    }
                            }
                        }
                    }
                page.startsWith(VadeliRoute.TRADE) -> {
                    val id = page.removePrefix(VadeliRoute.TRADE)
                    val symbol = positions.firstOrNull { it.id == id }?.symbol
                    val candles by key(symbol) {
                        produceState<List<Candle>?>(null) {
                            while (symbol != null) {
                                value = withContext(Dispatchers.IO) { runCatching { app.futures.client.klines(symbol, Timeframe.H1, CANDLES) }.getOrNull() } ?: value
                                delay(CANDLES_MS)
                            }
                        }
                    }
                    // Another trade of the row replaces this one, so back leaves the page at once.
                    val swap =
                        VadeliActions(
                            { if (it.startsWith(VadeliRoute.TRADE)) pages = pages.dropLast(1) + it else open(it) },
                            act.approve,
                            act.skip,
                            act.withdraw,
                            act.close,
                            act.coin,
                            act.ask,
                            act.otherAccount,
                        )
                    key(id) { TradePage(view, id, candles, swap, ::back) }
                }
                page.startsWith(VadeliRoute.WHY) -> WhyPage(view, page.removePrefix(VadeliRoute.WHY), act, busy, ::back)
                page == VadeliRoute.TOGETHER -> {
                    val coins = view.together.map { it.position.symbol }.toSortedSet().toList()
                    val moves by produceState<Moves?>(null, coins) {
                        value = withContext(Dispatchers.IO) { runCatching { SameBet.moves(app.futures.client, coins) }.getOrNull() }
                    }
                    TogetherPage(view, moves, ::back)
                }
                page.startsWith(VadeliRoute.OWN) -> {
                    val part = VadeliRoute.partOf(page)
                    key(page) {
                        MoneyPage(stringResource(part?.title ?: R.string.vd_own), ::back) {
                            FuturesSettingsSection(app, part, { open(VadeliRoute.own(it)) }, account)
                        }
                    }
                }
                page.startsWith(VadeliRoute.CHART) -> {
                    val symbol = page.removePrefix(VadeliRoute.CHART).ifEmpty { null }
                    SubPage(symbol ?: stringResource(R.string.futures_tab_chart), ::back) {
                        ChartTab(
                            feeRoundTrip = rules.feeRoundTrip,
                            client = app.futures.client,
                            symbol = symbol,
                            drawings = proposals.filter { it.symbol == symbol }.maxByOrNull { it.createdAt }?.drawings.orEmpty(),
                            positions = positions.filter { it.closedAt == null && it.symbol.equals(symbol, ignoreCase = true) },
                            timeframe = chartTimeframe,
                            onTimeframe = { chartTimeframe = it },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                page == VadeliRoute.SCANS ->
                    SubPage(stringResource(R.string.cockpit_tab_candidates), ::back) {
                        val events = remember(scans, proposals, positions) { Cockpit.timeline(scans, proposals, positions).take(TIMELINE_MAX) }
                        CandidatesTab(
                            scans,
                            active,
                            events,
                            showEmpty = stored != null,
                            onCoin = { coin = it },
                            onAsk = { askAssistant(context, it) },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                page == VadeliRoute.STRATEGIES ->
                    strategies?.let { board -> StrategiesPanel(app, board, shownStrategy, { shownStrategy = it }, ::back) }
                page == VadeliRoute.FULL_REPORT ->
                    SubPage(stringResource(R.string.daily_tab), ::back) {
                        Column(Modifier.fillMaxSize().padding(horizontal = Space.sm)) { DailyReportPanel(app) }
                    }
                else ->
                    SubPage(stringResource(if (page == VadeliRoute.TABLES) R.string.futures_tab_lessons else R.string.futures_tab_journal), ::back) {
                        Column(Modifier.fillMaxSize().padding(horizontal = Space.sm)) {
                            if (page == VadeliRoute.TABLES) {
                                LessonTables(app, stored, portfolio, lessonHighlight) { rule -> once { message = deleteLearnedRule(app, activity, rule, context) } }
                            } else {
                                JournalTab(positions, stored?.lessons.orEmpty(), marks.prices, now) { tradeId ->
                                    lessonHighlight = tradeId
                                    open(VadeliRoute.TABLES)
                                }
                            }
                        }
                    }
            }
        }
        message?.let { Told(it) { message = null } }
        if (page == null) {
            AskBar(
                onAsk = { askAssistant(context, context.getString(R.string.futures_ask_prompt)) },
                onChart = { open(VadeliRoute.CHART + (view.asking?.symbol ?: positions.firstOrNull { it.closedAt == null }?.symbol ?: watchlist.firstOrNull()).orEmpty()) },
                onJournal = { open(VadeliRoute.JOURNAL) },
            )
        }
    }
    coin?.let { c ->
        CoinDialog(
            c,
            onChart = {
                coin = null
                open(VadeliRoute.CHART + c.symbol)
            },
            onAsk = {
                coin = null
                askAssistant(context, it)
            },
            onDismiss = { coin = null },
        )
    }
    forgetting?.let { lesson ->
        AlertDialog(
            onDismissRequest = { forgetting = null },
            title = { Text(stringResource(R.string.vd_forget_title)) },
            text = { Text(stringResource(R.string.vd_forget_text)) },
            confirmButton = {
                TextButton(onClick = {
                    forgetting = null
                    once { withContext(Dispatchers.IO) { app.futures.store.deleteLessons(setOf(lesson.id)) } }
                }) { Text(stringResource(R.string.vd_forget)) }
            },
            dismissButton = { TextButton(onClick = { forgetting = null }) { Text(stringResource(R.string.vd_cancel)) } },
        )
    }
}

/** The four tabs under one bar; the user's own switches are one tap away. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Tabs(
    tab: Int,
    onTab: (Int) -> Unit,
    onBack: () -> Unit,
    onOwn: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    CpTopBar(
        stringResource(R.string.futures_settings),
        leading = { CpIconButton(CpIcons.ArrowBack, stringResource(R.string.back), onBack, tint = Cp.colors.labelPrimary) },
        actions = { CpIconButton(CpIcons.Sliders, stringResource(R.string.vd_own), onOwn, tint = Cp.colors.labelPrimary) },
    )
    SecondaryScrollableTabRow(selectedTabIndex = tab, containerColor = pageGround, edgePadding = 0.dp) {
        listOf(R.string.vd_tab_today, R.string.vd_tab_lab, R.string.vd_tab_learned, R.string.vd_tab_report).forEachIndexed { i, name ->
            Tab(tab == i, { onTab(i) }, text = { Text(stringResource(name), maxLines = 1) })
        }
    }
    Column(Modifier.fillMaxSize(), content = content)
}

/** A page that brings its own scroll. */
@Composable
private fun SubPage(
    title: String,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        CpTopBar(title, leading = { CpIconButton(CpIcons.ArrowBack, stringResource(R.string.back), onBack, tint = Cp.colors.labelPrimary) })
        content()
    }
}

/** The answer to the last tap, until it is tapped away or another page opens. */
@Composable
private fun Told(
    text: String,
    onDismiss: () -> Unit,
) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.xs).clip(Radius.md).background(c.bgModule)
            .clickable(onClickLabel = stringResource(R.string.cockpit_close), onClick = onDismiss).padding(Space.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = c.labelPrimary)
        Spacer(Modifier.size(Space.sm))
        Text(stringResource(R.string.cockpit_close), style = MaterialTheme.typography.labelLarge, color = c.accentText)
    }
}

@Composable
private fun AgentCard(
    card: Card,
    loosening: Boolean,
    onAccept: () -> Unit,
    onReject: () -> Unit,
) {
    key(card.id) { DecisionCard(card, true, onAccept, onReject, loosening = loosening) }
}

@Composable
private fun LessonTables(
    app: ClaventApp,
    stored: Stored?,
    portfolio: Long,
    highlight: String?,
    onDeleteRule: (LearnedRule) -> Unit,
) {
    val context = LocalContext.current
    val positions = stored?.positions.orEmpty()
    val rules by produceState(emptyList<LearnedRule>(), stored) {
        value = withContext(Dispatchers.IO) { app.futures.store.rules().filter { it.contextId == stored?.contextId } }
    }
    LessonsTab(
        lessons = stored?.lessons.orEmpty(),
        rules = rules,
        positions = remember(positions, portfolio) { positions.filter { it.kind == Kind.REAL || it.portfolio == portfolio } },
        proposals = stored?.proposals.orEmpty(),
        actions =
            LessonsActions(
                onDeleteRule = onDeleteRule,
                onProposeDemote = { row ->
                    askAssistant(
                        context,
                        context.getString(R.string.futures_lessons2_demote_prompt, row.rule, row.rightAsBlock, row.partialAsBlock, row.wrongAsBlock),
                    )
                },
                highlightTradeId = highlight,
            ),
    )
}

@Composable
internal fun rememberWallet(
    app: ClaventApp,
    useTestnet: Boolean,
    refresh: Int,
): WalletRead? {
    val read by key(useTestnet) {
        produceState<WalletRead?>(null, refresh) {
            value =
                withContext(Dispatchers.IO) {
                    val env = if (useTestnet) FuturesEnv.DEMO else FuturesEnv.REAL
                    app.futures.client.wallet(if (useTestnet) DEMO_URL else REAL_URL, app.futuresSettings.credentials(env))
                }
        }
    }
    return read
}

/** Every signal of a strategy the user could trade, with what the real order made of it. */
@Composable
private fun rememberPairs(
    app: ClaventApp,
    changes: Long,
): List<SignalPair> {
    val pairs by produceState(emptyList<SignalPair>(), changes) {
        value =
            withContext(Dispatchers.IO) {
                val store = app.futures.store
                ExecutionLab.pairs(store.strategyTrades(), store.positions(Kind.REAL), store.proposals(Int.MAX_VALUE), app.futures.client.contextId())
            }
    }
    return pairs
}

@Composable
private fun rememberLearned(
    app: ClaventApp,
    changes: Long,
    refresh: Int,
): LearnedView? {
    val learned by produceState<LearnedView?>(null, changes, refresh) {
        val read =
            runCatching {
                withContext(Dispatchers.IO) {
                    val store = app.futures.store
                    val contextId = app.futures.client.contextId()
                    val all = app.futuresSettings.ruleChanges()
                    val positions = store.positions()
                    LearnedView.of(
                        views = ruleChangeViews(app.agentRules, all, positions, contextId, CHANGES_READ),
                        changes = all,
                        positions = positions,
                        proposals = store.proposals(Int.MAX_VALUE).filter { it.contextId == contextId },
                        rules = store.rules().filter { it.contextId == contextId },
                        lessons = store.lessons().filter { it.contextId == contextId },
                        contextId = contextId,
                        portfolio = app.futuresSettings.paperResetAt.value,
                        changedAt = app.agentRules::changedAt,
                        now = app.futures.clock(),
                    )
                }
            }
        val failure = read.exceptionOrNull()
        if (failure is CancellationException) throw failure
        if (failure != null) DiagLog.error("futures-learned", "what was learned could not be read", failure)
        read.getOrNull()?.let { value = it }
    }
    return learned
}

/** What the pages need from the phone's own store, for the account in use. */
private class Stored(
    val contextId: String?,
    val proposals: List<Proposal>,
    val positions: List<Position>,
    val journal: List<JournalLine>,
    val lessons: List<Lesson>,
    val card: Card?,
) {
    companion object {
        suspend fun read(app: ClaventApp): Stored {
            val store = app.futures.store
            val contextId = app.futures.client.contextId()
            val positions = store.positions().filter { it.contextId == contextId }
            // Only what the screen shows: the recent window plus every open or waiting row, not the whole table.
            val recent = store.visibleProposals(VISIBLE_PROPOSAL_LIMIT).filter { it.contextId == contextId }
            // A long-lived position's source proposal can fall out of the recent window; those are read by id.
            val known = recent.map { it.id }.toSet()
            val sources =
                positions.mapNotNull { it.proposalId }.filter { it !in known }.distinct()
                    .mapNotNull { store.proposal(it) }.filter { it.contextId == contextId }
            return Stored(
                contextId,
                recent + sources,
                positions,
                store.journal(200).filter { it.contextId == contextId },
                store.lessons().filter { it.contextId == contextId },
                store.openCards().firstOrNull { it.contextId == contextId },
            )
        }
    }
}

private const val TIMELINE_MAX = 40
private const val CHANGES_READ = 200
private const val CANDLES = 72
private const val CANDLES_MS = 60_000L
private const val CLOCK_MS = 15_000L

/** Recent proposals the screen loads per reload; OPEN and PENDING rows always ride along (see visibleProposals). */
private const val VISIBLE_PROPOSAL_LIMIT = 100

/** Store-change bursts collapse into one reload after this quiet period. */
private const val RELOAD_DEBOUNCE_MS = 400L

private fun clockText(at: Long): String = Instant.ofEpochMilli(at).atZone(TradingDay.zone).format(DateTimeFormatter.ofPattern("HH:mm"))

/** Shown when the account sync or the mark-price poller failed: the rows below are the last known values, not live. */
@Composable
private fun StaleDataBanner(
    poller: MarkPricePoller,
    syncFailed: Boolean,
    lastSyncedAt: Long?,
) {
    val marks by poller.state.collectAsState()
    if (!offlineShown(poller, syncFailed)) return
    val updatedAt = listOfNotNull(lastSyncedAt, marks.updatedAt).maxOrNull()
    val text =
        if (updatedAt != null) {
            stringResource(R.string.futures_last_updated_offline, clockText(updatedAt))
        } else {
            stringResource(R.string.futures_offline)
        }
    Text(
        text,
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Space.lg, vertical = Space.xs)
            .background(Cp.colors.warnSoft, RoundedCornerShape(8.dp))
            .padding(Space.md),
        style = MaterialTheme.typography.bodySmall,
        color = Cp.colors.onWarnSoft,
    )
}

/** Binance rejected the key: names the address to add to the IP list and copies it on a tap. */
@Composable
private fun KeyAlertBanner(alert: KeyAlert) {
    val context = LocalContext.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Space.lg, vertical = Space.xs)
            .background(Cp.colors.warnSoft, RoundedCornerShape(8.dp))
            .padding(Space.md),
    ) {
        Text(alert.noticeText(context), style = MaterialTheme.typography.bodySmall, color = Cp.colors.onWarnSoft)
        alert.ip?.let { ip ->
            // Its word starts where the sentence above it starts.
            TextButton(onClick = { copyIp(context, ip) }, contentPadding = PaddingValues(0.dp)) {
                Text(stringResource(R.string.futures_key_alert_copy), color = Cp.colors.onWarnSoft)
            }
        }
    }
}

/**
 * Whether the offline banner shows: real connectivity (a validated network through the shared
 * ConnectivityManager probe), a failed account sync, or stale mark prices. Connectivity alone
 * must suffice — opening the screen in airplane mode fails no fetch yet, because the sync is
 * still pending and the mark poller may have no symbols to tick.
 */
@Composable
private fun offlineShown(
    poller: MarkPricePoller,
    syncFailed: Boolean,
): Boolean {
    val marks by poller.state.collectAsState()
    val context = LocalContext.current
    val probe = remember(context) { AndroidNetworkProbe(context) }
    val online by probe.online.collectAsState(initial = probe.isOnline())
    return offlineBannerVisible(online, syncFailed, marks.stale)
}

/** Cancel directly on STOP, even when Compose has already paused frame delivery. */
@Composable
internal fun WhileStartedEffect(
    vararg keys: Any?,
    block: suspend CoroutineScope.() -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, *keys) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED, block)
    }
}
