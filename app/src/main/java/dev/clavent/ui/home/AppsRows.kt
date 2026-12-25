package dev.clavent.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpSearchField
import dev.clavent.ui.theme.Hairline
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.captionCase
import dev.clavent.ui.theme.panelFill

/** An uppercase section caption ("ALANLAR", "MİNİ UYGULAMALARIN"), read as a heading. */
@Composable
fun SectionCaption(text: String) {
    Text(
        captionCase(text, androidx.compose.ui.platform.LocalConfiguration.current.locales[0]),
        Modifier.semantics { heading() },
        style = MaterialTheme.typography.labelMedium,
        color = Cp.colors.labelSecondary,
    )
}

@Composable
fun MiniAppSearchField(
    query: String,
    onQuery: (String) -> Unit,
) {
    CpSearchField(query, onQuery, stringResource(R.string.apps_search_hint), Modifier.padding(horizontal = Space.page, vertical = Space.sm))
}

@Composable
internal fun hueColor(hue: AreaHue): Color {
    val c = Cp.colors
    return when (hue) {
        AreaHue.VIOLET -> c.accentText
        AreaHue.GREEN -> c.success
        AreaHue.BLUE -> c.info
        AreaHue.AMBER -> c.warn
        AreaHue.PINK -> c.error
    }
}

/** One ALANLAR tile: coloured glyph in a soft circle, the area name and its live line. */
@Composable
fun AreaCard(
    area: AreaEntry,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val c = Cp.colors
    Column(
        modifier
            .heightIn(min = 104.dp)
            .clip(Radius.xl)
            .panelFill()
            .border(Hairline, c.border, Radius.xl)
            .clickable(role = Role.Button, onClickLabel = area.title, onClick = onClick)
            .padding(Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        val tint = hueColor(area.hue)
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(Modifier.size(36.dp).clip(Radius.md).background(tint.copy(alpha = 0.10f)), contentAlignment = Alignment.Center) {
                Icon(area.icon, null, Modifier.size(20.dp), tint = tint)
            }
            Icon(CpIcons.ChevronRight, null, Modifier.size(16.dp), tint = c.labelTertiary)
        }
        Text(
            area.title,
            style = MaterialTheme.typography.titleMedium,
            color = c.labelPrimary,
        )
        Text(
            areaLine(area),
            style = MaterialTheme.typography.bodyMedium,
            color =
                when (area.tone) {
                    AreaValueTone.POSITIVE -> c.success
                    AreaValueTone.NEGATIVE -> c.error
                    AreaValueTone.NORMAL -> c.labelSecondary
                },
            fontWeight = if (area.tone == AreaValueTone.NORMAL) null else FontWeight.SemiBold,
        )
    }
}

/**
 * The gradient tile of a mini app: the manifest's own glyph when it declared an icon
 * ([miniAppIcon]); legacy apps without one keep their own first letter on the same gradient.
 */
@Composable
private fun MiniAppTile(entry: MiniAppEntryUi) {
    Box(
        Modifier.size(52.dp).clip(Radius.lg).background(miniAppTileBrush(entry.id)),
        contentAlignment = Alignment.Center,
    ) {
        val glyph = miniAppIcon(entry.iconKey)
        if (glyph != null) {
            Icon(glyph, null, Modifier.size(26.dp), tint = Color.White)
        } else {
            Text(
                miniAppTileInitial(entry),
                style = MaterialTheme.typography.titleLarge,
                color = Color.White,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/** Name and version chip of a mini-app row. */
@Composable
private fun MiniAppTitle(entry: MiniAppEntryUi) {
    val c = Cp.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        Text(
            entry.name,
            Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.titleMedium,
            color = c.labelPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            stringResource(R.string.apps_version, entry.version),
            Modifier.clip(Radius.sm).background(c.bgModule).padding(horizontal = Space.xs, vertical = Space.xxs),
            style = MaterialTheme.typography.labelSmall,
            color = c.labelSecondary,
        )
    }
}

/** The network pill of a mini-app row: grey without hosts, accented with the first host named. */
@Composable
private fun MiniAppNetworkPill(entry: MiniAppEntryUi) {
    val c = Cp.colors
    val networkContext = LocalContext.current
    val network =
        miniAppNetworkLine(
            entry.hosts,
            noneLine = stringResource(R.string.apps_network_none),
            hostsLine = { count, host ->
                networkContext.resources.getQuantityString(R.plurals.apps_network_hosts, count, count, host)
            },
        )
    Row(
        Modifier.clip(CircleShape).background(c.bgModule).padding(horizontal = Space.sm, vertical = Space.xxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        Box(
            Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (entry.hosts.isEmpty()) c.labelTertiary else c.info),
        )
        Text(
            network,
            style = MaterialTheme.typography.labelMedium,
            color = if (entry.hosts.isEmpty()) c.labelSecondary else c.info,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The ⋯ menu of a mini-app row: details here, removal/rollback asked in the chat (policy decides). */
@Composable
internal fun MiniAppMenu(
    entry: MiniAppEntryUi,
    onDetails: () -> Unit,
    onAsk: (String) -> Unit,
) {
    val c = Cp.colors
    var menuOpen by remember(entry.id) { mutableStateOf(false) }
    val askDelete = stringResource(R.string.apps_ask_delete, entry.name)
    val askRollback = stringResource(R.string.apps_ask_rollback, entry.name)
    Box {
        CpIconButton(
            CpIcons.MoreVertical,
            stringResource(R.string.apps_actions),
            { menuOpen = true },
            tint = c.labelTertiary,
        )
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.apps_menu_details)) },
                onClick = {
                    menuOpen = false
                    onDetails()
                },
            )
            if (entry.versions.size > 1) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.apps_menu_rollback_chat)) },
                    onClick = {
                        menuOpen = false
                        onAsk(askRollback)
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.apps_menu_delete_chat), color = c.error) },
                onClick = {
                    menuOpen = false
                    onAsk(askDelete)
                },
            )
        }
    }
}

/** One installed mini app: gradient tile, name + version chip, tools line, network pill, ⋯ menu. */
@Composable
fun MiniAppRow(
    onOpen: () -> Unit,
    entry: MiniAppEntryUi,
    onDetails: () -> Unit,
    onAsk: (String) -> Unit,
) {
    val c = Cp.colors
    val toolsLine =
        if (entry.toolCount > 0) {
            pluralStringResource(R.plurals.apps_tools_count, entry.toolCount, entry.toolCount)
        } else {
            stringResource(R.string.apps_no_tools)
        }
    val descriptionLine = miniAppDescription(entry, fallback = toolsLine)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(Radius.xl)
            .panelFill()
            .border(Hairline, c.border, Radius.xl)
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(Space.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        MiniAppTile(entry)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
            MiniAppTitle(entry)
            Text(
                descriptionLine,
                style = MaterialTheme.typography.bodyMedium,
                color = c.labelSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            MiniAppNetworkPill(entry)
        }
        MiniAppMenu(entry, onDetails, onAsk)
    }
}

/** The mini-app list of the apps screen: rows, or the empty / no-match line. */
@Composable
fun AppsMiniSection(
    onOpen: (MiniAppEntryUi) -> Unit,
    miniApps: List<MiniAppEntryUi>,
    shownMini: List<MiniAppEntryUi>,
    onDetails: (MiniAppEntryUi) -> Unit,
    onAsk: (String) -> Unit,
) {
    when {
        miniApps.isEmpty() ->
            Text(
                stringResource(R.string.apps_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = Cp.colors.labelSecondary,
            )
        shownMini.isEmpty() ->
            Text(
                stringResource(R.string.apps_no_match),
                style = MaterialTheme.typography.bodyMedium,
                color = Cp.colors.labelSecondary,
            )
        else ->
            shownMini.forEach { entry ->
                MiniAppRow({ onOpen(entry) }, entry, onDetails = { onDetails(entry) }, onAsk = onAsk)
            }
    }
}
