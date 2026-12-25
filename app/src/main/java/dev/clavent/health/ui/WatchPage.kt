package dev.clavent.health.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.health.HealthMetric
import dev.clavent.health.WATCH_TOOL
import dev.clavent.health.WatchMemory
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolRegistry
import dev.clavent.ui.settings.HEALTH_METRIC_LABELS
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.SettingsRow
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.loadingBlock
import dev.clavent.ui.theme.page
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal class WatchActions(
    val teach: () -> Unit = {},
    val read: () -> Unit = {},
    val daily: () -> Unit = {},
    val forget: () -> Unit = {},
)

/** The watch's own app, read by the phone (ADR-0113 slice 5): the permission, the learned way and what it brings. */
@Composable
internal fun WatchPage(
    app: ClaventApp,
    onAsk: (String) -> Unit,
    onBack: () -> Unit,
) {
    val desk = app.healthDesk.watch
    val context = LocalContext.current
    val version by desk.version.collectAsState()
    val memory by produceState<WatchMemory?>(null, version) { value = withContext(Dispatchers.IO) { desk.state() } }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val actions =
        WatchActions(
            teach = {
                app.scope.launch(Dispatchers.IO) { desk.allow(true) }
                onAsk(context.getString(R.string.watch_ask_teach))
            },
            read = {
                busy = true
                failed = false
                // The watch's app comes to the front, so the work must not end with this page.
                app.scope.launch {
                    val r = ToolRegistry.liveHandler?.call(WATCH_TOOL, buildJsonObject { put("action", "read") })
                    ToolRegistry.liveHandler?.call("app_open", buildJsonObject { put("package", context.packageName) })
                    failed = r == null || r.effect == Effect.FAILED || r.effect == Effect.NEEDS_USER
                    busy = false
                }
            },
            daily = { onAsk(context.getString(R.string.watch_ask_daily)) },
            forget = { app.scope.launch(Dispatchers.IO) { desk.allow(false) } },
        )
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().page()) {
        CpTopBar(stringResource(R.string.watch_title), leading = { CpIconButton(CpIcons.ArrowBack, stringResource(R.string.back), onBack, tint = Cp.colors.labelPrimary) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.page).padding(bottom = Space.xxl)) {
            memory?.let { WatchBody(it, busy, failed, actions) } ?: loadingBlock()
        }
    }
}

@Composable
internal fun ColumnScope.WatchBody(
    m: WatchMemory,
    busy: Boolean,
    failed: Boolean,
    act: WatchActions,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    val path = m.path
    if (path == null) {
        MoneyHeadline(stringResource(if (m.allowed) R.string.watch_allowed else R.string.watch_none))
        MoneyText(stringResource(R.string.watch_what))
        MoneySection(stringResource(R.string.watch_sees_title)) { MoneyText(stringResource(R.string.watch_sees)) }
        Buttons {
            CpButton(stringResource(if (m.allowed) R.string.watch_teach else R.string.watch_allow), act.teach)
            if (m.allowed) MoneyGo(stringResource(R.string.watch_deny), Modifier, Cp.colors.labelSecondary, act.forget)
        }
        return
    }
    MoneyHeadline(stringResource(if (m.lost) R.string.watch_lost else R.string.watch_reads, path.name))
    if (m.lost) MoneyText(stringResource(R.string.watch_lost_why))
    m.readAt?.let {
        val at = DateTimeFormatter.ofPattern("d MMMM HH:mm", LocalConfiguration.current.locales[0]).format(Instant.ofEpochMilli(it).atZone(zone))
        MoneyNote(stringResource(R.string.watch_read_at, at))
    }
    WatchWay(m)
    if (failed && !m.lost) MoneyNote(stringResource(R.string.watch_failed))
    Buttons {
        if (m.lost) {
            CpButton(stringResource(R.string.watch_teach_again), act.teach)
        } else {
            CpButton(stringResource(if (busy) R.string.watch_reading else R.string.watch_read_now), act.read, enabled = !busy)
        }
        MoneyGo(stringResource(R.string.watch_forget), Modifier, Cp.colors.labelSecondary, act.forget)
    }
    if (!m.lost) {
        MoneySection(stringResource(R.string.watch_more)) {
            MoneyLine(stringResource(R.string.watch_daily), stringResource(R.string.watch_daily_how), onClick = act.daily)
            MoneyLine(stringResource(R.string.watch_teach_again), stringResource(R.string.watch_teach_again_when), onClick = act.teach, last = true)
        }
    }
    MoneyNote(stringResource(R.string.watch_not_cuff), Modifier.padding(top = Space.md))
}

@Composable
private fun Buttons(content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.lg), verticalAlignment = Alignment.CenterVertically) { content() }
}

/** The way as the phone walks it, top to bottom: small dots are taps, rings the places where a value stands. */
@Composable
private fun WatchWay(m: WatchMemory) {
    val path = m.path ?: return
    val stops =
        path.steps.mapNotNull { s ->
            val metric = HealthMetric.byKey(s.spot?.metric)
            if (metric != null) metric to stringResource(HEALTH_METRIC_LABELS.getValue(metric)) else s.move?.let { moved(it, path.name) }?.let { null to it }
        }
    Column(Modifier.padding(top = Space.lg)) {
        stops.forEachIndexed { i, (metric, name) ->
            val came = metric != null && metric.key in m.brought
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
                Rail(first = i == 0, last = i == stops.lastIndex, value = metric != null, came = came && !m.lost)
                Text(
                    name,
                    Modifier.weight(1f).padding(vertical = if (metric != null) Space.md else Space.xs),
                    style = if (metric != null) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodySmall,
                    color = if (metric != null) Cp.colors.labelPrimary else Cp.colors.labelTertiary,
                )
                if (metric != null && m.readAt != null) {
                    Text(
                        stringResource(if (came) R.string.watch_came else R.string.watch_not_there),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (came) Cp.colors.success else Cp.colors.labelTertiary,
                    )
                }
            }
        }
    }
}

@Composable
private fun Rail(
    first: Boolean,
    last: Boolean,
    value: Boolean,
    came: Boolean,
) {
    val c = Cp.colors
    Canvas(Modifier.width(36.dp).fillMaxHeight()) {
        val x = 9.dp.toPx()
        val y = size.height / 2
        val pen = 1.6.dp.toPx()
        if (!first) drawLine(c.borderStrong, Offset(x, 0f), Offset(x, y), pen)
        if (!last) drawLine(c.borderStrong, Offset(x, y), Offset(x, size.height), pen)
        if (!value) {
            drawCircle(c.labelTertiary, 3.dp.toPx(), Offset(x, y))
            return@Canvas
        }
        drawCircle(c.bgBase, 9.dp.toPx(), Offset(x, y))
        if (came) drawCircle(c.success, 7.dp.toPx(), Offset(x, y)) else drawCircle(c.labelTertiary, 6.dp.toPx(), Offset(x, y), style = Stroke(2.dp.toPx()))
    }
}

/** A step in the user's words; waiting is no step anyone sees. */
@Composable
private fun moved(
    step: JsonObject,
    app: String,
): String? {
    val said = { key: String -> (step[key] as? JsonPrimitive)?.contentOrNull }
    return when (said("action")) {
        "open" -> app
        "tap" -> said("target")?.takeUnless { it.startsWith("#") } ?: stringResource(R.string.watch_step_tap)
        "scroll" -> stringResource(R.string.watch_step_scroll)
        "key" -> stringResource(R.string.watch_step_back)
        else -> null
    }
}

/** The row that leads here, with where it stands. */
@Composable
internal fun WatchRow(
    app: ClaventApp,
    onOpen: () -> Unit,
) {
    val version by app.healthDesk.watch.version.collectAsState()
    val m by produceState<WatchMemory?>(null, version) { value = withContext(Dispatchers.IO) { app.healthDesk.watch.state() } }
    val status =
        if (m?.path == null) {
            R.string.watch_row_off
        } else if (m?.lost == true) {
            R.string.watch_row_lost
        } else {
            R.string.watch_row_on
        }
    SettingsRow(stringResource(R.string.watch_title), status = if (m == null) null else stringResource(status), icon = CpIcons.Clock, onClick = onOpen)
}
