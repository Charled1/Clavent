package dev.clavent.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.ui.home.hueColor
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space

private const val WIDE_TEXT = 1.3f

/** The Menü page's places: the big areas as tiles with today's one line, the rest below them, all of it in the open. */
@Composable
internal fun MenuPlaces(
    areas: List<DrawerPlace>,
    others: List<DrawerPlace>,
) {
    // Large text gets the whole width; a cut name helps nobody.
    val columns = if (LocalConfiguration.current.fontScale >= WIDE_TEXT) 1 else 2
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        areas.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                row.forEach { Tile(it, Modifier.weight(1f)) }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Text(
            stringResource(R.string.menu_others),
            Modifier.padding(top = Space.md, start = Space.sm).semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
            color = Cp.colors.labelPrimary,
        )
        Column {
            others.chunked(columns).forEach { row ->
                Row {
                    row.forEach { Place(it, Modifier.weight(1f)) }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** Para, Yaşam and İş with their rooms and crews, one tap above everything else. */
@Composable
internal fun AreasDoor(onClick: () -> Unit) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth().padding(bottom = Space.sm).clip(Radius.lg).background(c.bgModule).clickable(role = Role.Button, onClick = onClick).heightIn(min = 64.dp).padding(Space.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        Icon(CpIcons.Grid, null, Modifier.size(20.dp), tint = c.accentText)
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.nav_areas), style = MaterialTheme.typography.titleMedium, color = c.labelPrimary)
            Text(stringResource(R.string.areas_door), style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
        }
    }
}

@Composable
private fun Tile(
    p: DrawerPlace,
    modifier: Modifier,
) {
    val c = Cp.colors
    Column(
        modifier.clip(Radius.lg).background(c.bgLayer2).clickable(role = Role.Button, onClick = p.onClick).heightIn(min = 92.dp).padding(Space.md),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            Icon(p.icon, null, Modifier.size(20.dp), tint = hueColor(p.hue))
            Text(p.label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = c.labelPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (p.badge > 0) Count(p.badge)
        }
        // A tile without today's line says so instead of standing half empty.
        Text(p.value ?: stringResource(R.string.areas_nothing), style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
