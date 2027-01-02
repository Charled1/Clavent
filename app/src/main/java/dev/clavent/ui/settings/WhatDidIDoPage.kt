package dev.clavent.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.mcp.BulkUndo
import dev.clavent.mcp.BulkUndoItem
import dev.clavent.mcp.ErrorCode
import dev.clavent.mcp.ToolRegistry
import dev.clavent.mcp.UndoLedger
import dev.clavent.mcp.failed
import dev.clavent.mcp.snapshot
import dev.clavent.ui.ApprovalKind
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpFilterChip
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Hairline
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.searchAnchor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private const val REFUSED_ICON_ALPHA = 0.14f

/**
 * Settings → "Ne yaptım?" (Stitch 45): the audit log as today's agent actions, grouped by hour.
 * This page replaces the raw-text audit dialog the Security page used to open (same file, same 24-hour
 * window); the row there now opens this page. Bulk undo draws its checkboxes from the live in-memory undo
 * ledger (tokens never reach the audit log, ADR-0047), and each audit card instead carries the real verdict,
 * how it was answered, and — for a sent message or moved money — why there is nothing to undo.
 */
@Composable
fun WhatDidIDoPage(resumed: Int) {
    val context = LocalContext.current
    val lines by produceState(emptyList<String>(), resumed) {
        value =
            withContext(Dispatchers.IO) {
                runCatching { File(context.filesDir, "logs/audit.log").readLines() }.getOrDefault(emptyList())
            }
    }
    val zone = remember { ZoneId.systemDefault() }
    val today = remember(resumed) { LocalDate.now(zone) }
    var filter by remember { mutableStateOf(WhatDidIFilter.TODAY) }
    val groups =
        remember(lines, filter, today) {
            val actions = parseWhatDidIActions(auditWindowLines(lines, Instant.now()))
            groupWhatDidIActions(filterWhatDidIActions(actions, filter, today, zone), zone)
        }
    val locale = LocalConfiguration.current.locales[0]
    var undoEntries by remember(resumed) { mutableStateOf(BulkUndo.selectable(UndoLedger.shared.snapshot())) }
    var selectedUndo by remember(resumed) { mutableStateOf(emptySet<String>()) }
    var undoResults by remember(resumed) { mutableStateOf(emptyMap<String, BulkUndoItem>()) }
    val scope = rememberCoroutineScope()
    WhatDidIContent(
        groups = groups,
        filter = filter,
        header = WhatDidIDayHeader(formatReleaseDateShort(today, locale), zone),
        onFilter = { filter = it },
        undo =
            BulkUndoUiState(
                entries = undoEntries,
                selected = selectedUndo,
                results = undoResults,
                onToggle = { token ->
                    selectedUndo = if (token in selectedUndo) selectedUndo - token else selectedUndo + token
                },
                onUndoSelected = {
                    val picked = undoEntries.filter { it.token in selectedUndo }
                    scope.launch {
                        val result =
                            BulkUndo.undoAll(picked) { name, args ->
                                ToolRegistry.liveHandler?.call(name, args)
                                    ?: failed(ErrorCode.UNAVAILABLE, "Phone tools are not ready")
                            }
                        val done = result.items.filter { it.undone }.map { it.token }.toSet()
                        undoResults = undoResults + result.items.associateBy { it.token }
                        undoEntries = undoEntries.filter { it.token !in done }
                        selectedUndo = emptySet()
                    }
                },
            ),
    )
}

/** The whole page body, stateless: date, filter chips, then one hour header and its action cards. */
@Composable
internal fun WhatDidIContent(
    groups: List<WhatDidIHourGroup>,
    filter: WhatDidIFilter,
    header: WhatDidIDayHeader,
    onFilter: (WhatDidIFilter) -> Unit,
    undo: BulkUndoUiState = BulkUndoUiState(),
) {
    val zone = header.zone
    val c = Cp.colors
    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
        Row(Modifier.fillMaxWidth()) {
            Spacer(Modifier.weight(1f))
            Text(header.dateText, style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            WhatDidIFilter.entries.forEach { option ->
                WhatDidIFilterChip(option, selected = option == filter) { onFilter(option) }
            }
        }
        if (undo.entries.isNotEmpty()) {
            BulkUndoSection(undo)
        }
        if (groups.isEmpty()) {
            StitchCard {
                Text(
                    stringResource(R.string.what_did_i_do_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.labelSecondary,
                    modifier = Modifier.padding(Space.lg),
                )
            }
        }
        groups.forEach { group ->
            WhatDidIHourHeader(formatWhatDidIHour(group.hour))
            group.actions.forEach { action -> WhatDidIActionCard(action, zone) }
        }
    }
}

/** One mockup chip ("Bugün" …): filled accent when selected, hairline outline otherwise. */
@Composable
private fun WhatDidIFilterChip(
    filter: WhatDidIFilter,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val label =
        stringResource(
            when (filter) {
                WhatDidIFilter.TODAY -> R.string.what_did_i_do_today
                WhatDidIFilter.OUTWARD -> R.string.what_did_i_do_outward
                WhatDidIFilter.MONEY -> R.string.what_did_i_do_money
                WhatDidIFilter.SCREEN -> R.string.what_did_i_do_screen
            },
        )
    CpFilterChip(selected, onClick, label)
}

/** "09:00" with its hairline running to the card edge, as on the mockup timeline. */
@Composable
private fun WhatDidIHourHeader(hourText: String) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        Text(hourText, style = MaterialTheme.typography.labelMedium, color = c.labelSecondary)
        HorizontalDivider(Modifier.weight(1f), color = c.border)
    }
}

/** One audit action: kind icon, time, the real verdict pill, what happened, and how it was answered. */
@Composable
private fun WhatDidIActionCard(
    action: WhatDidIAction,
    zone: ZoneId,
) {
    val c = Cp.colors
    StitchCard {
        Row(
            Modifier.padding(Space.lg),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            WhatDidIIconCircle(action)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        formatWhatDidITime(action.at, zone),
                        style = MaterialTheme.typography.bodySmall,
                        color = c.labelTertiary,
                    )
                    Spacer(Modifier.weight(1f))
                    WhatDidIStatusPill(action.status)
                }
                Text(
                    action.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = c.labelPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.searchAnchor(action.title),
                )
                whatDidIViaText(action.via)?.let { viaText ->
                    Box(
                        Modifier.clip(CircleShape).background(c.bgModule)
                            .padding(horizontal = Space.md, vertical = Space.xs),
                    ) {
                        Text(
                            viaText,
                            style = MaterialTheme.typography.labelMedium,
                            color = c.labelSecondary,
                            maxLines = 1,
                        )
                    }
                }
                undoBlockText(action)?.let { note ->
                    Text(note, style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
                }
            }
        }
    }
}

/** The round kind module at a card's left; a refused action tints it with the error colour. */
@Composable
private fun WhatDidIIconCircle(action: WhatDidIAction) {
    val c = Cp.colors
    val refused = action.status == WhatDidIStatus.REFUSED
    Box(
        Modifier.size(40.dp).clip(CircleShape)
            .background(if (refused) c.error.copy(alpha = REFUSED_ICON_ALPHA) else c.bgModule),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            whatDidIIcon(action.kind),
            null,
            Modifier.size(20.dp),
            tint = if (refused) c.error else c.accentText,
        )
    }
}

/** The card's top-right pill: the audit verdict itself (allowed / refused / plain record). */
@Composable
private fun WhatDidIStatusPill(status: WhatDidIStatus) {
    val c = Cp.colors
    val (bg, fg, borderColor) =
        when (status) {
            WhatDidIStatus.ALLOWED -> Triple(c.accentSoft, c.accentText, null as Color?)
            WhatDidIStatus.REFUSED -> Triple(Color.Transparent, c.error, c.error)
            WhatDidIStatus.OTHER -> Triple(c.bgModule, c.labelSecondary, null)
        }
    val text =
        stringResource(
            when (status) {
                WhatDidIStatus.ALLOWED -> R.string.what_did_i_do_allowed
                WhatDidIStatus.REFUSED -> R.string.what_did_i_do_refused
                WhatDidIStatus.OTHER -> R.string.what_did_i_do_info
            },
        )
    Box(
        Modifier.clip(CircleShape).background(bg)
            .then(if (borderColor != null) Modifier.border(Hairline, borderColor, CircleShape) else Modifier)
            .padding(horizontal = Space.md, vertical = Space.xs),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = fg, maxLines = 1)
    }
}

/** The icon per approval kind (the same classification the approval cards use). */
private fun whatDidIIcon(kind: ApprovalKind): ImageVector =
    when (kind) {
        ApprovalKind.MESSAGE -> CpIcons.Chat
        ApprovalKind.MONEY -> CpIcons.Wallet
        ApprovalKind.SCREEN -> CpIcons.Grid
        ApprovalKind.LOCK -> CpIcons.Shield
        ApprovalKind.SYSTEM -> CpIcons.Terminal
        ApprovalKind.OTHER -> CpIcons.List
    }

/** How the action was answered, in the mockup's sub-pill words; NONE/OTHER carry no honest label and stay hidden. */
@Composable
private fun whatDidIViaText(via: WhatDidIVia): String? =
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
