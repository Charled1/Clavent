package dev.clavent.sports.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.sports.Board
import dev.clavent.sports.Game
import dev.clavent.sports.GameState
import dev.clavent.sports.Moment
import dev.clavent.sports.Side
import dev.clavent.sports.SportsHub
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.panelFill
import dev.clavent.ui.theme.panelLine
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Games one under the other: when, who, the score. [dated] writes the day too, for a list that runs over many. */
@Composable
internal fun GameLines(
    hub: SportsHub,
    games: List<Game>,
    league: Boolean = true,
    dated: Boolean = false,
    /** The day the page shows: a game after midnight says which day it is on. */
    day: LocalDate? = null,
    onOpen: (Game) -> Unit,
) {
    val version by hub.prefs.version.collectAsState()
    val followed = remember(version) { hub.favorites().map { it.id }.toSet() }
    games.forEachIndexed { i, g ->
        val other = day != null && g.state == GameState.PRE && dateOf(hub, g) != day
        val mark = if (dated || other) listOfNotNull(dayOf(hub, g), hourOf(hub, g.start).takeIf { g.state == GameState.PRE }).joinToString("\n") else clockOf(hub, g)
        GameLine(g, mark, if (league) hub.leagueById(g.leagueId)?.name else null, followed) { onOpen(g) }
        if (i < games.lastIndex) HorizontalDivider(color = Cp.colors.border)
    }
}

@Composable
private fun GameLine(
    g: Game,
    mark: String,
    league: String?,
    followed: Set<String>,
    onClick: () -> Unit,
) {
    val c = Cp.colors
    val tone =
        when (g.state) {
            GameState.LIVE -> c.error
            GameState.PRE -> c.accentText
            GameState.POST -> c.labelTertiary
        }
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(mark, Modifier.width(scaled(56.dp)), style = MaterialTheme.typography.labelLarge, color = tone, maxLines = 2)
        Column(Modifier.weight(1f)) {
            SideLine(g.home, g.home.teamId in followed, g.state != GameState.PRE)
            SideLine(g.away, g.away.teamId in followed, g.state != GameState.PRE)
            Disputed(g)
            if (league != null) Text(league, style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
        }
    }
}

@Composable
private fun SideLine(
    s: Side,
    mine: Boolean,
    started: Boolean,
) {
    val c = Cp.colors
    val weight = if (mine) FontWeight.SemiBold else FontWeight.Normal
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(s.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (started) {
            Text(s.score?.toString().orEmpty(), Modifier.padding(start = Space.md), style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary, fontWeight = weight)
        }
    }
}

/** Two sources give different scores: the other one's is said, not hidden. */
@Composable
internal fun Disputed(
    g: Game,
    modifier: Modifier = Modifier,
) {
    val (home, away) = g.otherScore ?: return
    Text(stringResource(R.string.sports_other_source, home, away), modifier, style = MaterialTheme.typography.bodySmall, color = Cp.colors.warn)
}

/** A game being played now stands out from the lines: the score large, who scored under each side. */
@Composable
internal fun LiveGame(
    hub: SportsHub,
    g: Game,
    onOpen: (Game) -> Unit,
) {
    val version by hub.prefs.version.collectAsState()
    val watched = remember(version, g.id) { g.id in hub.prefs.watches() }
    LiveCard(g, hub.leagueName(g.leagueId), clockOf(hub, g), watched, {
        hub.prefs.watchMoments(g.id, if (watched) emptySet() else setOf(Moment.FINAL), g.leagueId)
    }) { onOpen(g) }
}

@Composable
internal fun LiveCard(
    g: Game,
    league: String,
    clock: String,
    watched: Boolean,
    onWatch: () -> Unit,
    onOpen: () -> Unit,
) {
    val c = Cp.colors
    Column(
        Modifier.padding(top = Space.md).fillMaxWidth().clip(Radius.lg).panelFill().panelLine(Radius.lg)
            .clickable(onClickLabel = stringResource(R.string.sports_vs, g.home.name, g.away.name), role = Role.Button, onClick = onOpen)
            .padding(horizontal = Space.lg).padding(top = Space.lg, bottom = Space.xs),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
            Text(league, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = c.labelTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(clock, style = MaterialTheme.typography.labelLarge, color = c.error)
        }
        MatchScore(g)
        Scorers(g)
        MoneyGo(stringResource(if (watched) R.string.sports_unwatch else R.string.sports_watch), Modifier, onClick = onWatch)
    }
}

/** Each side's scorers under its own name. */
@Composable
internal fun Scorers(g: Game) {
    val home = scorers(g, g.home)
    val away = scorers(g, g.away)
    if (home.isEmpty() && away.isEmpty()) return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xl)) {
        listOf(home, away).forEach { names ->
            Text(
                names.joinToString("\n"),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelSecondary,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** What could not be read, with the way to read it again, and how old the rest is when the source stayed silent.
 * The leagues that did load answer from the hub's cache, so [onRetry] asks the source only for the missing ones. */
@Composable
internal fun ReadNotes(
    hub: SportsHub,
    b: Board,
    onRetry: () -> Unit,
) {
    if (b.failed.isNotEmpty()) {
        Warned(stringResource(R.string.sports_failed, b.failed.joinToString(", ") { it.name }))
        MoneyGo(stringResource(R.string.sports_retry_missing), Modifier, onClick = onRetry)
    }
    b.staleAtMs?.let { Stale(hub, it, b.budgetExhausted) }
}

@Composable
internal fun Stale(
    hub: SportsHub,
    at: Long,
    spent: Boolean = false,
) {
    val time = DateTimeFormatter.ofPattern("d MMM HH:mm", LocalConfiguration.current.locales[0]).withZone(hub.zone).format(Instant.ofEpochMilli(at))
    Warned(stringResource(if (spent) R.string.sports_budget_exhausted else R.string.sports_feed_stale, time))
}

@Composable
private fun Warned(text: String) {
    Text(text, Modifier.padding(vertical = Space.xs), style = MaterialTheme.typography.bodySmall, color = Cp.colors.warn)
}

/** A column of figures keeps its words at large text. */
@Composable
internal fun scaled(width: Dp): Dp = width * LocalDensity.current.fontScale.coerceIn(1f, 1.6f)

internal fun hourOf(
    hub: SportsHub,
    at: Long,
): String = DateTimeFormatter.ofPattern("HH:mm").withZone(hub.zone).format(Instant.ofEpochMilli(at))

internal fun dateOf(
    hub: SportsHub,
    g: Game,
): LocalDate = Instant.ofEpochMilli(g.start).atZone(hub.zone).toLocalDate()

/** "Bugün", "Yarın", else "27 Ara". */
@Composable
internal fun dayOf(
    hub: SportsHub,
    g: Game,
): String {
    val date = dateOf(hub, g)
    return when (date) {
        hub.today() -> stringResource(R.string.sports_today)
        hub.today().plusDays(1) -> stringResource(R.string.sports_tomorrow)
        else -> date.format(DateTimeFormatter.ofPattern("d MMM", LocalConfiguration.current.locales[0])).trimEnd('.')
    }
}

/** Start time before the game, the live clock (with the quarter in basketball) during, how it ended after. */
@Composable
internal fun clockOf(
    hub: SportsHub,
    g: Game,
): String {
    val ctx = LocalContext.current
    return when {
        g.off != null -> stringResource(offName(checkNotNull(g.off)))
        g.state == GameState.PRE -> hourOf(hub, g.start)
        g.state == GameState.POST && g.clock.trim().lowercase() in PLAIN_ENDS -> stringResource(R.string.sports_over)
        else -> periodClock(g) { id, args -> ctx.getString(id, *args) }
    }
}

/** The sources' own words for a game that simply ended; extra time and penalties stay as they say them. */
private val PLAIN_ENDS = setOf("", "ft", "final", "full time")
