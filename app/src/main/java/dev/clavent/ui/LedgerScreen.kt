package dev.clavent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.crew.AgentFace
import dev.clavent.crew.CREW_WORDS
import dev.clavent.crew.FACE_ROW
import dev.clavent.ledger.Ledger
import dev.clavent.ledger.LedgerBasis
import dev.clavent.ledger.LedgerData
import dev.clavent.ledger.LedgerEntry
import dev.clavent.ledger.ThinkingToday
import dev.clavent.mcp.BulkUndo
import dev.clavent.mcp.ErrorCode
import dev.clavent.mcp.ToolRegistry
import dev.clavent.mcp.UndoLedger
import dev.clavent.mcp.failed
import dev.clavent.mcp.snapshot
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpSearchField
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.panelFill
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date

/** Everything Kayıt shows, already read; tests draw any day from it. */
internal data class LedgerUi(
    val all: List<LedgerEntry>,
    val today: LocalDate,
    val zone: ZoneId,
    val thinking: ThinkingToday? = null,
    /** Lines whose undo ran a moment ago, with how it ended. */
    val undone: Map<String, Boolean> = emptyMap(),
)

internal class LedgerActs(
    val undo: (LedgerEntry) -> Unit = {},
    val open: (LedgerEntry) -> Unit = {},
    val stopAll: (() -> Unit)? = null,
    val details: () -> Unit = {},
    val cost: () -> Unit = {},
)

/** Kayıt: who did what, when, resting on what, and the way back. */
@Composable
internal fun LedgerScreen(
    app: ClaventApp,
    onNavigate: (Destination) -> Unit,
    onDetails: () -> Unit,
    onCost: () -> Unit,
) {
    val resumed = rememberResumeCount()
    val runs by app.tasks.runHistory.collectAsState()
    var round by remember { mutableIntStateOf(0) }
    var all by remember { mutableStateOf<List<LedgerEntry>?>(null) }
    var thinking by remember { mutableStateOf<ThinkingToday?>(null) }
    var undone by remember { mutableStateOf(emptyMap<String, Boolean>()) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(resumed, runs, round) {
        withContext(Dispatchers.IO) { LedgerData.read(app) to runCatching { LedgerData.thinking(app) }.getOrNull() }.let { (read, cost) ->
            all = read
            thinking = cost
        }
    }
    LedgerPage(
        all?.let { LedgerUi(it, LocalDate.now(), ZoneId.systemDefault(), thinking, undone) },
        LedgerActs(
            undo = { e ->
                scope.launch {
                    val entry = UndoLedger.shared.snapshot().filter { it.token == e.undo }
                    val result = BulkUndo.undoAll(entry) { name, args -> ToolRegistry.liveHandler?.call(name, args) ?: failed(ErrorCode.UNAVAILABLE, "Phone tools are not ready") }
                    undone = undone + (e.id to (result.items.any { it.undone }))
                    round++
                }
            },
            open = { e -> onNavigate(if (e.opens == "futures") Destination.FUTURES else Destination.AUTOMATION) },
            details = onDetails,
            cost = onCost,
        ),
    )
}

@Composable
internal fun LedgerPage(
    ui: LedgerUi?,
    acts: LedgerActs,
) {
    val res = LocalContext.current.resources
    var query by rememberSaveable { mutableStateOf("") }
    var whole by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        CpTopBar(stringResource(R.string.nav_ledger), actions = { StopAllPill(acts.stopAll) })
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = Space.page, vertical = Space.sm)) {
            item(key = "search") { CpSearchField(query, { query = it }, stringResource(R.string.ledger_search)) }
            if (ui == null) return@LazyColumn
            if (query.isNotBlank()) {
                val found = Ledger.find(ui.all, query, res.configuration.locales[0]) { e -> searchable(e, res) }
                if (found.isEmpty()) item(key = "none") { Quiet(stringResource(R.string.ledger_not_found)) }
                items(found, key = { it.id }) { Line(it, ui, acts, day = true) }
                return@LazyColumn
            }
            ui.thinking?.let { t -> item(key = "cost") { Thinking(t, acts.cost) } }
            val money = Ledger.money(ui.all, ui.today, ui.zone)
            if (money.isNotEmpty()) {
                item(key = "money") {
                    Column(Modifier.fillMaxWidth().padding(top = Space.md).clip(Radius.xl).panelFill().padding(horizontal = Space.lg, vertical = Space.md)) {
                        Text(stringResource(R.string.ledger_money), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = Cp.colors.accentText)
                        money.forEach { Line(it, ui, acts, last = it == money.last()) }
                    }
                }
            }
            val rest = Ledger.rest(ui.all, ui.today, ui.zone)
            val told = if (whole) rest else rest.filter { !it.looked }
            val looks = rest.size - rest.count { !it.looked }
            if (rest.isEmpty() && money.isEmpty()) item(key = "quiet") { Quiet(stringResource(R.string.ledger_empty)) }
            items(told, key = { it.id }) { Line(it, ui, acts) }
            if (looks > 0 && !whole) {
                item(key = "looks") { More(pluralStringResource(R.plurals.ledger_looks, looks, looks)) { whole = true } }
            }
            item(key = "details") { More(stringResource(R.string.ledger_details), acts.details) }
        }
    }
}

private fun searchable(
    e: LedgerEntry,
    res: android.content.res.Resources,
): String = listOfNotNull(LedgerData.words(e, res), e.title, CREW_WORDS[e.who]?.let { res.getString(it.name) }).joinToString(" ")

@Composable
private fun Quiet(text: String) = Text(text, Modifier.padding(vertical = Space.xl), style = MaterialTheme.typography.bodyLarge, color = Cp.colors.labelSecondary)

@Composable
private fun More(
    text: String,
    onClick: () -> Unit,
) = CpButton(text, onClick, Modifier.fillMaxWidth().padding(top = Space.md), primary = false)

/** Today's thinking: what it cost where the service says so, else how much was thought; the bar only against a real limit. */
@Composable
private fun Thinking(
    t: ThinkingToday,
    onClick: () -> Unit,
) {
    val c = Cp.colors
    val locale = LocalContext.current.resources.configuration.locales[0]
    val cost =
        t.usd?.let { usd ->
            stringResource(R.string.ledger_cost, NumberFormat.getCurrencyInstance(locale).apply { currency = java.util.Currency.getInstance("USD") }.format(usd))
        } ?: pluralStringResource(R.plurals.ledger_turns, t.turns, t.turns)
    Column(
        Modifier.fillMaxWidth().clip(Radius.md).clickable(role = Role.Button, onClick = onClick).padding(vertical = Space.md),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(cost, style = MaterialTheme.typography.titleSmall, color = c.labelPrimary)
            Text(
                if (t.used == null) stringResource(R.string.ledger_no_limit) else stringResource(R.string.ledger_limit, NumberFormat.getPercentInstance(locale).format(t.used)),
                style = MaterialTheme.typography.bodyMedium,
                color = if (t.used != null && t.used >= FULL) c.error else c.labelSecondary,
            )
        }
        if (t.used != null) {
            Box(Modifier.fillMaxWidth().height(10.dp).clip(Radius.sm).background(c.bgModule)) {
                Box(Modifier.fillMaxWidth(t.used).fillMaxHeight().background(if (t.used >= FULL) c.error else c.accent))
            }
        }
        if (t.used != null && t.used >= FULL) Text(stringResource(R.string.ledger_limit_full), style = MaterialTheme.typography.bodySmall, color = c.error)
    }
}

private const val FULL = 1f

@Composable
private fun Line(
    e: LedgerEntry,
    ui: LedgerUi,
    acts: LedgerActs,
    last: Boolean = false,
    day: Boolean = false,
) {
    val c = Cp.colors
    val context = LocalContext.current
    val res = context.resources
    val time = clock(context, e.at)
    val name = CREW_WORDS[e.who]?.let { stringResource(it.name) } ?: stringResource(R.string.app_name_short)
    val date = if (day) e.at.atZone(ui.zone).toLocalDate().takeIf { it != ui.today }?.format(DateTimeFormatter.ofPattern("d MMM", res.configuration.locales[0])) else null
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = Space.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            AgentFace(e.who, FACE_ROW, awake = !e.refused)
            Column(Modifier.weight(1f)) {
                Text(listOfNotNull(date, time, name).joinToString(", "), style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
                Text(LedgerData.words(e, res), style = MaterialTheme.typography.titleSmall, color = if (e.refused) c.labelSecondary else c.labelPrimary)
                LedgerData.detail(
                    e,
                )?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
                Text(basis(e), style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
            }
            val said = ui.undone[e.id]
            when {
                said != null ->
                    Text(
                        stringResource(if (said) R.string.ledger_undone else R.string.ledger_undo_failed),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (said) c.success else c.error,
                    )
                e.undo != null -> CpButton(stringResource(R.string.ledger_undo), { acts.undo(e) }, primary = false)
                e.opens != null -> CpButton(stringResource(R.string.ledger_open), { acts.open(e) }, primary = false)
            }
        }
        if (!last) HorizontalDivider(color = c.border)
    }
}

@Composable
private fun basis(e: LedgerEntry): String =
    stringResource(
        when {
            e.refused && e.tool.isEmpty() -> R.string.ledger_basis_failed
            e.refused -> R.string.ledger_basis_refused
            e.basis == LedgerBasis.YOU -> R.string.ledger_basis_you
            e.basis == LedgerBasis.PERMISSION -> R.string.ledger_basis_permission
            e.basis == LedgerBasis.TASK_RULE -> R.string.ledger_basis_task
            e.basis == LedgerBasis.OWN_RULE -> if (e.opens == "futures") R.string.ledger_basis_futures else R.string.ledger_basis_auto
            else -> R.string.ledger_basis_none
        },
    )

private fun clock(
    context: android.content.Context,
    at: Instant,
): String = android.text.format.DateFormat.getTimeFormat(context).format(Date.from(at))
