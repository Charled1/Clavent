package dev.clavent.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.budget.ui.*
import dev.clavent.mcp.*
import dev.clavent.ui.settings.*
import dev.clavent.ui.theme.*
import dev.clavent.ui.theme.rubOut
import dev.clavent.ui.theme.rubOutLayer
import kotlinx.coroutines.*
import java.io.File
import java.time.*

@Composable
internal fun ReachPage(resumed: Int) {
    val context = LocalContext.current
    val records by produceState<Result<List<WhatDidIAction>>?>(null, resumed) {
        value =
            withContext(Dispatchers.IO) {
                runCatching {
                    val file = File(context.filesDir, "logs/audit.log")
                    parseWhatDidIActions(auditWindowLines(if (file.exists()) file.readLines() else emptyList(), Instant.now()))
                }
            }
    }
    val now by produceState(ZonedDateTime.now(), resumed) {
        while (true) {
            value = ZonedDateTime.now()
            delay(15000)
        }
    }
    var results by remember(resumed) { mutableStateOf(emptyList<BulkUndoItem>()) }
    var busy by remember { mutableStateOf(false) }
    val entries = remember(now, resumed, results) { BulkUndo.selectable(UndoLedger.shared.snapshot()) }
    val scope = rememberCoroutineScope()
    val data = records ?: return

    fun dispatchUndo(picked: List<UndoEntry>) {
        if (!busy) {
            busy = true
            scope.launch {
                try {
                    val result =
                        BulkUndo.undoAll(picked) { name, args ->
                            ToolRegistry.liveHandler?.call(name, args) ?: failed(ErrorCode.UNAVAILABLE, "Phone tools are not ready")
                        }
                    results = results + result.items
                } finally {
                    busy = false
                }
            }
        }
    }
    if (data.isFailure) {
        MoneyText(stringResource(R.string.reach_error))
        ReachUndo(entries, results, now, busy, ::dispatchUndo)
        return
    }
    ReachContent(reachDay(data.getOrThrow(), now), entries, results, busy, ::dispatchUndo)
}

@Composable
private fun Reach.label() =
    stringResource(
        when (this) {
            Reach.PHONE -> R.string.reach_phone
            Reach.SCREEN -> R.string.reach_screen
            Reach.OUT -> R.string.reach_out
            Reach.MONEY -> R.string.reach_money
        },
    )

@Composable
internal fun ReachContent(
    day: ReachDay,
    entries: List<UndoEntry> = emptyList(),
    results: List<BulkUndoItem> = emptyList(),
    busy: Boolean = false,
    undo: (List<UndoEntry>) -> Unit = {},
) {
    var filter by remember(day.now.toLocalDate()) { mutableStateOf<Reach?>(null) }
    val c = Cp.colors
    Column(Modifier.fillMaxWidth()) {
        if (day.actions.isEmpty()) {
            MoneyHeadline(stringResource(R.string.reach_empty))
        } else {
            MoneyHeadline(stringResource(R.string.reach_summary, day.actions.size, day.lane(Reach.OUT).size))
        }
        if (day.refused > 0) MoneyText(stringResource(R.string.reach_refused, day.refused))
        Spacer(Modifier.height(Space.lg))
        Reach.entries.forEach { lane ->
            val actions = day.lane(lane)
            val label = lane.label()
            val ink =
                when (lane) {
                    Reach.PHONE -> c.success
                    Reach.MONEY -> c.warn
                    else -> c.accent
                }
            Row(
                Modifier.fillMaxWidth().semantics { contentDescription = label }.clickable {
                    filter = lane.takeUnless { it == filter }
                }.heightIn(min = Space.touch),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    label,
                    Modifier.weight(.42f).padding(end = Space.sm),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (filter == lane) c.accentText else c.labelSecondary,
                )
                Box(Modifier.weight(.58f).rubOutLayer(), contentAlignment = Alignment.CenterStart) {
                    Canvas(Modifier.fillMaxWidth().height(28.dp)) {
                        drawLine(c.borderStrong, Offset(0f, center.y), Offset(size.width, center.y), 1.dp.toPx())
                        actions.sortedBy { it.status == WhatDidIStatus.REFUSED }.forEach {
                            val x = axis(it.at.atZone(day.now.zone).toLocalTime().toSecondOfDay(), day.end * 3600, size.width)
                            val denied = it.status == WhatDidIStatus.REFUSED
                            val top = Offset(x, center.y - 9.dp.toPx())
                            val bottom = Offset(x, center.y + 9.dp.toPx())
                            if (denied) drawLine(c.bgBase, top, bottom, 4.dp.toPx())
                            drawLine(
                                if (denied) c.warn else ink,
                                top,
                                bottom,
                                2.5.dp.toPx(),
                                StrokeCap.Round,
                                if (denied) PathEffect.dashPathEffect(floatArrayOf(1f, 5.dp.toPx())) else null,
                            )
                        }
                    }
                    if (actions.isEmpty()) {
                        Text(
                            stringResource(R.string.reach_none),
                            Modifier.rubOut().padding(horizontal = Space.xs),
                            style = MaterialTheme.typography.bodySmall,
                            color = c.labelTertiary,
                        )
                    }
                }
                Text(
                    actions.size.toString(),
                    Modifier.widthIn(min = 38.dp).wrapContentWidth(Alignment.End),
                    color = if (actions.isEmpty()) c.labelTertiary else c.labelPrimary,
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(end = 38.dp)) {
            Spacer(Modifier.weight(.42f))
            Row(Modifier.weight(.58f), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf(0, day.end / 2, day.end).distinct().forEach {
                    Text(it.toString().padStart(2, '0'), style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
                }
            }
        }
        ReachUndo(entries, results, day.now, busy, undo)
        MoneySection(filter?.label() ?: stringResource(R.string.reach_all)) {
            if (filter != null) MoneyGo(stringResource(R.string.reach_all), Modifier) { filter = null }
            val shown = day.lane(filter)
            if (shown.isEmpty()) MoneyNote(stringResource(R.string.reach_none))
            shown.forEach { action -> ReachLine(action, day.now.zone) }
        }
    }
}

@Composable
private fun ReachLine(
    action: WhatDidIAction,
    zone: ZoneId,
) {
    var open by remember(action) { mutableStateOf(false) }
    val c = Cp.colors
    val status =
        stringResource(
            when (action.status) {
                WhatDidIStatus.ALLOWED -> R.string.what_did_i_do_allowed
                WhatDidIStatus.REFUSED -> R.string.what_did_i_do_refused
                WhatDidIStatus.OTHER -> R.string.what_did_i_do_info
            },
        )
    Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = Space.md)) {
        Text(formatWhatDidITime(action.at, zone), Modifier.padding(end = Space.md), color = c.labelTertiary, style = MaterialTheme.typography.bodyMedium)
        Column(Modifier.weight(1f)) {
            Text(action.title, Modifier.searchAnchor(action.title), color = if (action.status == WhatDidIStatus.REFUSED) c.warn else c.labelPrimary)
            if (open) {
                MoneyNote(listOfNotNull(status, reachVia(action.via), action.tool).joinToString(" · "))
                undoBlockText(action)?.let { MoneyNote(it) }
            }
        }
    }
    HorizontalDivider(color = c.border)
}

@Composable
private fun reachVia(via: WhatDidIVia): String? =
    when (via) {
        WhatDidIVia.USER -> stringResource(R.string.what_did_i_do_via_user)
        WhatDidIVia.USER_DENIED -> stringResource(R.string.what_did_i_do_via_user_denied)
        WhatDidIVia.TASK_ALLOW_LIST -> stringResource(R.string.what_did_i_do_via_task)
        WhatDidIVia.SILENT -> stringResource(R.string.what_did_i_do_via_silent)
        WhatDidIVia.HARDLINE -> stringResource(R.string.what_did_i_do_via_hardline)
        WhatDidIVia.OWNER -> stringResource(R.string.what_did_i_do_via_owner)
        WhatDidIVia.TIMEOUT -> stringResource(R.string.what_did_i_do_via_timeout)
        WhatDidIVia.CANCELLED -> stringResource(R.string.what_did_i_do_via_cancelled)
        WhatDidIVia.ERROR -> stringResource(R.string.what_did_i_do_via_error)
        WhatDidIVia.GRANT -> stringResource(R.string.what_did_i_do_via_grant)
        WhatDidIVia.AUTO -> stringResource(R.string.what_did_i_do_via_auto)
        WhatDidIVia.OTHER, WhatDidIVia.NONE -> null
    }
