package dev.clavent.ui

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.rememberPortfolio
import dev.clavent.crew.CrewInk
import dev.clavent.engine.CrewArea
import dev.clavent.invest.InvestFormat
import dev.clavent.ledger.LedgerData
import dev.clavent.ledger.LedgerEntry
import dev.clavent.tools.calendar.CalEvent
import dev.clavent.ui.home.Eyes
import dev.clavent.ui.home.HomeFacts
import dev.clavent.ui.home.rememberAreaLines
import dev.clavent.ui.home.todayEvents
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpChip
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpSegmented
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZonedDateTime
import java.util.Date

/** What one area says about itself, from its records only. */
internal data class AreaUi(
    val say: String,
    /** The one figure that matters there, with its name; null where the area has none. */
    val big: Pair<String, String>? = null,
    val rows: List<AreaRow> = emptyList(),
    val team: TeamUi = TeamUi(),
)

internal class AreaActs(
    /** The area's own page; null where the area lives in the chat only. */
    val open: (() -> Unit)? = null,
    val ask: (String) -> Unit = {},
    val crew: () -> Unit = {},
)

private val GROUPS = listOf(CrewArea.MONEY to R.string.crew_area_money, CrewArea.LIFE to R.string.crew_area_life, CrewArea.WORK to R.string.crew_area_work)

/** Alanlar: Para, Yaşam and İş, each with its rooms. A room shows the user's own state or the crew that works there. */
@Composable
internal fun AreasScreen(
    app: ClaventApp,
    onBack: (() -> Unit)?,
    onRoom: (Room) -> Unit,
    onAsk: (String) -> Unit,
    onCrew: () -> Unit,
) {
    var room by rememberSaveable { mutableStateOf(Room.BUDGET) }
    var team by rememberSaveable { mutableStateOf(false) }
    val acts = AreaActs(if (room in Room.chatOnly) null else ({ onRoom(room) }), onAsk, onCrew)
    AreasView(room, team, rememberArea(app, room), System.currentTimeMillis(), { room = it }, { team = it }, onBack, acts)
}

@Composable
private fun rememberArea(
    app: ClaventApp,
    room: Room,
): AreaUi {
    val context = LocalContext.current
    val res = context.resources
    val now = ZonedDateTime.now()
    val lines = rememberAreaLines(app, true)
    val hidden by app.mainMoneyPrefs.hideAmounts.collectAsState()
    val portfolio by rememberPortfolio(app)
    val posts by app.social.posts.collectAsState()
    val corner by app.opportunity.corner.store.state.collectAsState()
    val team = rememberTeam(app, room)
    val resumed = rememberResumeCount()
    val work by produceState(emptyList<LedgerEntry>(), room, resumed) { value = withContext(Dispatchers.IO) { lastWork(LedgerData.read(app), room.crew.toList()) } }
    val events by produceState<List<CalEvent>?>(null, resumed) { value = withContext(Dispatchers.IO) { runCatching { todayEvents(app, now.toLocalDate(), now.zone) }.getOrNull() } }
    val clock = { t: Instant -> DateFormat.getTimeFormat(context).format(Date.from(t)) }
    val done = work.map { AreaRow(LedgerData.detail(it) ?: LedgerData.words(it, res), DateUtils.getRelativeTimeSpanString(it.at.toEpochMilli()).toString()) }
    val nothing = stringResource(R.string.areas_nothing)
    val said = done.firstOrNull()?.what ?: nothing
    return when (room) {
        Room.CALENDAR -> {
            val rows = events?.let { restOfDay(it, now.toInstant().toEpochMilli(), clock, stringResource(R.string.areas_whole_day)) }
            AreaUi(
                stringResource(
                    if (events == null) {
                        R.string.day_calendar_closed
                    } else if (rows.isNullOrEmpty()) {
                        R.string.areas_day_free
                    } else {
                        R.string.areas_day_busy
                    },
                ),
                events?.let { stringResource(R.string.areas_today) to pluralStringResource(R.plurals.areas_events, it.size, it.size) },
                rows.orEmpty(),
                team,
            )
        }
        Room.SOCIAL -> {
            val week = postWeek(posts.posts, now.toInstant().toEpochMilli())
            val day = { t: Long -> DateUtils.formatDateTime(context, t, DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_TIME) }
            AreaUi(
                if (week.sent > 0) pluralStringResource(R.plurals.areas_posts_out, week.sent, week.sent) else stringResource(R.string.areas_posts_none),
                stringResource(R.string.areas_posts_week) to "${week.sent}",
                listOfNotNull(
                    week.next?.let {
                        AreaRow(stringResource(R.string.areas_posts_next), day(it.at))
                    },
                    week.yours.takeIf { it > 0 }?.let { AreaRow(stringResource(R.string.areas_posts_yours), "$it") },
                ) + done,
                team,
            )
        }
        Room.INVEST -> {
            val held = portfolio?.takeIf { it.classes.isNotEmpty() }
            val total = held?.takeIf { !hidden }?.let { InvestFormat.tl(it.totalTry) }
            AreaUi(
                if (held == null) {
                    stringResource(R.string.areas_invest_none)
                } else if (work.isEmpty() && total != null) {
                    stringResource(R.string.areas_invest_open)
                } else {
                    said
                },
                total?.let { stringResource(R.string.areas_invest_total) to it },
                done,
                team,
            )
        }
        Room.OPPORTUNITY -> AreaUi(HomeFacts(res, hidden, now.zone) { "" }.opportunity(corner) ?: nothing, null, done, team)
        Room.BUDGET -> AreaUi(lines["budget"] ?: nothing, null, done, team)
        Room.FUTURES -> AreaUi(lines["futures"] ?: stringResource(R.string.areas_futures_off), null, done, team)
        Room.HEALTH -> AreaUi(lines["health"] ?: nothing, null, done, team)
        Room.GOALS -> AreaUi(lines["goals"] ?: nothing, null, done, team)
        Room.SPORTS -> AreaUi(lines["sports"] ?: nothing, null, done, team)
        else -> AreaUi(said, null, done.drop(1), team)
    }
}

@Composable
internal fun AreasView(
    room: Room,
    team: Boolean,
    ui: AreaUi,
    now: Long,
    onPick: (Room) -> Unit,
    onTeam: (Boolean) -> Unit,
    onBack: (() -> Unit)?,
    acts: AreaActs,
) {
    val c = Cp.colors
    Column(Modifier.fillMaxSize()) {
        CpTopBar(
            stringResource(R.string.nav_areas),
            leading = onBack?.let { back -> { CpIconButton(CpIcons.ArrowBack, stringResource(R.string.back), back, tint = c.labelPrimary) } },
            actions = { StopAllPill() },
        )
        CpSegmented(
            GROUPS.map { stringResource(it.second) },
            GROUPS.indexOfFirst { it.first == room.area }.coerceAtLeast(0),
            { i -> onPick(Room.entries.first { it.area == GROUPS[i].first }) },
            Modifier.padding(horizontal = Space.page),
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Space.page, vertical = Space.sm),
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            Room.entries.filter { it.area == room.area }.forEach { r -> CpChip(stringResource(r.title), { onPick(r) }, Modifier.semantics { selected = r == room }, active = r == room) }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.page).padding(bottom = Space.xl)) {
            Column(
                Modifier.fillMaxWidth().padding(
                    top = Space.sm,
                ).background(CrewInk.ink, RoundedCornerShape(FACE)).border(6.dp, CrewInk.wing, RoundedCornerShape(FACE)).padding(horizontal = 22.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Space.md),
            ) {
                Eyes(small = true)
                Text(
                    ui.say,
                    Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                    color = CrewInk.bone,
                    textAlign = TextAlign.Center,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            CpSegmented(listOf(stringResource(room.own), stringResource(R.string.room_team)), if (team) 1 else 0, { onTeam(it == 1) }, Modifier.padding(vertical = Space.md))
            if (team) TeamPage(room, ui.team, now, acts.crew, Modifier.fillMaxWidth()) else Own(ui, acts.open)
        }
        AskHere(stringResource(room.ask), acts.ask)
    }
}

private val FACE = 44.dp

@Composable
private fun Own(
    ui: AreaUi,
    open: (() -> Unit)?,
) {
    val c = Cp.colors
    ui.big?.let { (name, value) ->
        Text(name, style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
        Text(value, Modifier.padding(bottom = Space.sm), style = MaterialTheme.typography.headlineLarge, color = c.labelPrimary)
    }
    ui.rows.forEach { r ->
        Row(Modifier.fillMaxWidth().heightIn(min = Space.touch).padding(vertical = Space.sm), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
            Text(r.what, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(r.side, style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
        }
        HorizontalDivider(color = c.border)
    }
    if (open != null) CpButton(stringResource(R.string.areas_open), open, Modifier.padding(top = Space.lg))
}

/** A thing to say in this area. A tap puts it in the composer; nothing is sent by itself. */
@Composable
private fun AskHere(
    text: String,
    onAsk: (String) -> Unit,
) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Space.page, vertical = Space.sm).clip(CircleShape).background(c.bgLayer2)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.areas_ask_label)) { onAsk(text) }.heightIn(min = 52.dp).padding(horizontal = Space.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = c.labelSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(CpIcons.Chat, null, tint = c.accentText)
    }
}
