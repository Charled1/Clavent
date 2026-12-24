package dev.clavent.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.LocalHideAmounts
import dev.clavent.budget.ui.rememberPortfolio
import dev.clavent.budget.ui.shownTl
import dev.clavent.futures.Position
import dev.clavent.health.HealthMetric
import dev.clavent.health.HealthToday
import dev.clavent.health.MetricDay
import dev.clavent.invest.PortfolioView
import dev.clavent.ui.chat.DayFacts
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.rememberResumeCount
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.toolNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.NumberFormat
import java.time.ZoneId

/** Everything the apps screen reads off the main thread, in one snapshot per resume. */
private data class AppsReads(
    val facts: DayFacts,
    val positions: List<Position>,
    val healthDays: List<MetricDay>,
    val memoryCount: Int,
    val miniApps: List<MiniAppEntryUi>,
    val sportsGames: List<dev.clavent.sports.Game> = emptyList(),
    val sportsEnabled: (dev.clavent.sports.Sport) -> Boolean = { false },
)

/**
 * Uygulamalar (2.0 stitch 21): the app areas with a live line each, then the installed mini apps
 * (ADR-0061 store rows: name, version, tools, network hosts). The screen only displays and navigates:
 * removing or rolling back a mini app goes through the chat, so the approval policy still decides.
 */
@Composable
fun AppsScreen(
    app: ClaventApp,
    onBack: () -> Unit,
    onNavigate: (Destination) -> Unit,
    onNewMiniApp: () -> Unit,
    onAsk: (String) -> Unit,
) {
    val reads = rememberAppsReads(app)
    val portfolio by rememberPortfolio(app)
    val hidden by app.mainMoneyPrefs.hideAmounts.collectAsState()
    androidx.compose.runtime.CompositionLocalProvider(LocalHideAmounts provides hidden) {
        AppsContent(
            areas = moneyAreas(reads, portfolio) + lifeAreas(reads),
            miniApps = reads.miniApps,
            actions = AppsActions(onBack, onNavigate, onNewMiniApp, onAsk),
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/** The store reads of the apps screen (day facts, positions, health, memory count, mini-app listing). */
@Composable
private fun rememberAppsReads(app: ClaventApp): AppsReads {
    val context = LocalContext.current
    val resumed = rememberResumeCount()
    val facts by androidx.compose.runtime.produceState(DayFacts(), resumed) {
        value = withContext(Dispatchers.IO) { DayFacts.read(app) }
    }
    val positions by androidx.compose.runtime.produceState(emptyList<Position>(), resumed) {
        value =
            withContext(Dispatchers.IO) {
                runCatching { app.futures.store.positions() }.getOrDefault(emptyList())
            }
    }
    val healthDays by androidx.compose.runtime.produceState(emptyList<MetricDay>(), resumed) {
        value =
            withContext(Dispatchers.IO) {
                runCatching {
                    HealthToday.read(app.health, app.healthPrefs, System.currentTimeMillis(), ZoneId.systemDefault())
                }.getOrDefault(emptyList())
            }
    }
    val memoryCount by androidx.compose.runtime.produceState(0, resumed) {
        value = withContext(Dispatchers.IO) { runCatching { app.userMemory.all().size }.getOrDefault(0) }
    }
    val sportsGames by androidx.compose.runtime.produceState(emptyList<dev.clavent.sports.Game>(), resumed) {
        value =
            withContext(Dispatchers.IO) {
                runCatching { app.sports.board().games }.getOrDefault(emptyList())
            }
    }
    val miniApps by androidx.compose.runtime.produceState(emptyList<MiniAppEntryUi>(), resumed) {
        value =
            withContext(Dispatchers.IO) {
                runCatching {
                    val store =
                        dev.clavent.tools.miniapp.MiniAppStore(
                            File(context.filesDir, "apps"),
                            File(context.filesDir, "home/workspace/apps"),
                        )
                    store.listing().first.map { MiniAppEntryUi(it.id, store.versions(it.id), it.manifest) }
                }.getOrDefault(emptyList())
            }
    }
    return AppsReads(
        facts,
        positions,
        healthDays,
        memoryCount,
        miniApps,
        sportsGames,
        sportsEnabled = { sport -> app.sports.prefs.enabled(sport) },
    )
}

/** Today's step total when steps are tracked (the health area's line); null otherwise. */
private fun todaySteps(days: List<MetricDay>): Double? =
    days.firstOrNull { it.metric == HealthMetric.STEPS }?.let {
        HealthToday.todayTotal(it.week, System.currentTimeMillis(), ZoneId.systemDefault())
    }

/** The three money areas (budget, futures, investing) with their live lines. */
@Composable
private fun moneyAreas(
    reads: AppsReads,
    portfolio: PortfolioView?,
): List<AreaEntry> {
    val locale = LocalContext.current.resources.configuration.locales[0]
    val upTemplate = stringResource(R.string.apps_futures_up)
    val downTemplate = stringResource(R.string.apps_futures_down)
    val pnl =
        futuresPnlLine(
            reads.positions,
            locale,
            upLine = { upTemplate.format(it) },
            downLine = { downTemplate.format(it) },
        )
    return listOf(
        AreaEntry(
            CpIcons.Wallet,
            stringResource(R.string.nav_budget),
            reads.facts.budgetLeft ?: reads.facts.mainMoney,
            AreaValueTone.NORMAL,
            Destination.BUDGET,
            AreaHue.VIOLET,
            description = stringResource(R.string.apps_area_budget_desc),
        ),
        AreaEntry(
            CpIcons.Candles,
            stringResource(R.string.nav_futures),
            pnl?.first
                ?: reads.facts.openPositions.takeIf { it > 0 }?.let {
                    pluralStringResource(R.plurals.day_positions, it, it)
                },
            pnl?.second ?: AreaValueTone.NORMAL,
            Destination.FUTURES,
            AreaHue.GREEN,
            description = stringResource(R.string.apps_area_futures_desc),
        ),
        AreaEntry(
            CpIcons.Chart,
            stringResource(R.string.home_card_invest),
            portfolio?.takeIf { it.classes.isNotEmpty() }?.let { shownTl(it.totalTry) },
            AreaValueTone.NORMAL,
            Destination.BUDGET,
            AreaHue.BLUE,
            description = stringResource(R.string.apps_area_invest_desc),
        ),
    )
}

/** The three life areas (health, sports, memory) with their live lines. */
@Composable
private fun lifeAreas(reads: AppsReads): List<AreaEntry> {
    val locale = LocalContext.current.resources.configuration.locales[0]
    val stepsUnit = stringResource(R.string.health_unit_steps)
    val steps = todaySteps(reads.healthDays)
    return listOf(
        AreaEntry(
            CpIcons.Heart,
            stringResource(R.string.settings_health),
            steps?.let { "${NumberFormat.getIntegerInstance(locale).format(it.toLong())} $stepsUnit" },
            AreaValueTone.NORMAL,
            Destination.HEALTH,
            AreaHue.PINK,
            description = stringResource(R.string.apps_area_health_desc),
        ),
        AreaEntry(
            CpIcons.Ball,
            stringResource(R.string.sports_title),
            sportsLiveLine(reads.sportsGames, reads.sportsEnabled),
            AreaValueTone.NORMAL,
            Destination.SPORTS,
            AreaHue.AMBER,
            description = stringResource(R.string.apps_area_sports_desc),
        ),
        AreaEntry(
            CpIcons.Database,
            stringResource(R.string.nav_memory),
            reads.memoryCount.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.apps_memory_records, it, it) },
            AreaValueTone.NORMAL,
            Destination.MEMORY,
            AreaHue.VIOLET,
            description = stringResource(R.string.apps_area_memory_desc),
        ),
    )
}

/** The apps screen itself (stateless except the search field; screenshots feed it fixed rows). */
@Composable
fun AppsContent(
    areas: List<AreaEntry>,
    miniApps: List<MiniAppEntryUi>,
    actions: AppsActions,
    modifier: Modifier = Modifier,
) {
    var showSearch by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var running by remember { mutableStateOf<MiniAppEntryUi?>(null) }
    var detailsFor by remember { mutableStateOf<MiniAppEntryUi?>(null) }
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val shownMini = filterMiniApps(miniApps, query, locale)
    val active = running
    if (active != null) {
        MiniAppRunner(active, actions.onAsk, onDetails = { detailsFor = active }, onClose = { running = null })
    } else {
        Column(modifier.background(Cp.colors.bgBase)) {
            CpTopBar(
                stringResource(R.string.apps_title),
                leading = {
                    CpIconButton(
                        CpIcons.ArrowBack,
                        stringResource(R.string.back),
                        actions.onBack,
                        tint = Cp.colors.labelPrimary,
                    )
                },
                actions = {
                    CpIconButton(
                        CpIcons.Search,
                        stringResource(R.string.apps_search),
                        { showSearch = !showSearch },
                        tint = Cp.colors.labelPrimary,
                    )
                },
            )
            AnimatedVisibility(showSearch) {
                MiniAppSearchField(query, { query = it })
            }
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Space.page, vertical = Space.sm),
                verticalArrangement = Arrangement.spacedBy(Space.md),
            ) {
                AreaTiles(areas, actions)
                SectionCaption(stringResource(R.string.apps_mini_title))
                AppsMiniSection({ running = it }, miniApps, shownMini, { detailsFor = it }, actions.onAsk)
                NewMiniAppCard(actions.onNewMiniApp)
                Text(
                    stringResource(R.string.apps_isolation_note),
                    Modifier.fillMaxWidth().padding(horizontal = Space.lg),
                    style = MaterialTheme.typography.bodySmall,
                    color = Cp.colors.labelTertiary,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
    detailsFor?.let { entry -> MiniAppDetailsDialog(entry) { detailsFor = null } }
}

private const val MIN_TILE_WIDTH = 132

@Composable
private fun AreaTiles(
    areas: List<AreaEntry>,
    actions: AppsActions,
) {
    SectionCaption(stringResource(R.string.apps_areas))
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val tileWidth = (maxWidth - Space.md) / 2
        val columns = if (tileWidth < (MIN_TILE_WIDTH * LocalDensity.current.fontScale).dp) 1 else 2
        Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
            areas.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                    row.forEach { a -> AreaCard(a, Modifier.weight(1f).fillMaxHeight()) { actions.onNavigate(a.dest) } }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun MiniAppDetailsDialog(
    entry: MiniAppEntryUi,
    onDismiss: () -> Unit,
) {
    val none = stringResource(R.string.apps_details_none)
    val tools = toolNames(entry.manifest.tools, none)
    val hosts = entry.hosts.joinToString(", ").ifBlank { none }
    val versions = entry.versions.joinToString(", ").ifBlank { none }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(entry.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                Text(
                    stringResource(R.string.apps_version, entry.version),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Cp.colors.labelSecondary,
                )
                Text(
                    stringResource(
                        R.string.apps_details_description,
                        entry.description.ifBlank { none },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    stringResource(R.string.apps_details_versions, versions),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(stringResource(R.string.apps_details_tools, tools), style = MaterialTheme.typography.bodyMedium)
                Text(
                    stringResource(R.string.apps_details_network, hosts),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_close)) } },
    )
}

/** The dashed "+ Yeni mini uygulama" card: telling the chat is how a mini app is born (ADR-0061). */
@Composable
private fun NewMiniAppCard(onClick: () -> Unit) {
    val c = Cp.colors
    val accent = c.accentText
    val text =
        buildAnnotatedString {
            withStyle(SpanStyle(color = accent, fontWeight = FontWeight.SemiBold)) {
                append(stringResource(R.string.apps_new_title))
            }
            append(" — ")
            withStyle(SpanStyle(color = c.labelSecondary)) {
                append(stringResource(R.string.apps_new_sub))
            }
        }
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clip(Radius.xl)
            .dashedBorder(accent.copy(alpha = 0.55f))
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.apps_new_title), onClick = onClick)
            .padding(horizontal = Space.lg, vertical = Space.md),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
    }
}

/** Dash lengths of the new-mini-app outline (drawn, not bordered, so it can dash). */
private const val DASH_ON: Float = 14f
private const val DASH_OFF: Float = 10f

/** A dashed rounded outline (the new-mini-app card); the dash sits in the draw phase only. */
private fun Modifier.dashedBorder(color: Color): Modifier =
    drawBehind {
        drawRoundRect(
            color = color,
            cornerRadius = CornerRadius(20.dp.toPx(), 20.dp.toPx()),
            style =
                Stroke(
                    width = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(DASH_ON, DASH_OFF)),
                ),
        )
    }
