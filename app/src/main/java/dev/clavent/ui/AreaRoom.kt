package dev.clavent.ui

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.crew.AgentFace
import dev.clavent.crew.CREW_WORDS
import dev.clavent.crew.FACE_ROW
import dev.clavent.engine.CrewArea
import dev.clavent.engine.CrewState
import dev.clavent.engine.CrewStore
import dev.clavent.ledger.LedgerData
import dev.clavent.ledger.LedgerEntry
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpSegmented
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.LocalUnderTitle
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.UnderTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One area: which of the three groups it stands in, its name, who works there in the order the page shows them, and a thing to ask. */
internal enum class Room(
    val area: CrewArea,
    val title: Int,
    val ask: Int,
    val own: Int,
    vararg val crew: String,
) {
    BUDGET(CrewArea.MONEY, R.string.nav_budget, R.string.areas_ask_budget, R.string.room_account, "kayitci", "planlayici", "kanitci"),
    FUTURES(CrewArea.MONEY, R.string.nav_futures, R.string.areas_ask_futures, R.string.room_account, "gozcu", "yon", "piyasa", "denetci", "risk"),
    INVEST(CrewArea.MONEY, R.string.nav_invest, R.string.areas_ask_invest, R.string.room_account, "fon", "bilanco", "denetci"),
    OPPORTUNITY(CrewArea.MONEY, R.string.opp_title, R.string.areas_ask_opportunity, R.string.room_state, "iz", "denetci", "denemeci"),
    HEALTH(CrewArea.LIFE, R.string.settings_health, R.string.areas_ask_health, R.string.room_state, "olcumcu", "hatirlatici", "yazar"),
    GOALS(CrewArea.LIFE, R.string.goals_title, R.string.areas_ask_goals, R.string.room_state, "koc", "kanitci", "gunkuran"),
    CALENDAR(CrewArea.LIFE, R.string.home_card_calendar, R.string.areas_ask_calendar, R.string.room_state, "gunkuran", "gezgin", "hatirlatici"),
    SPORTS(CrewArea.LIFE, R.string.sports_title, R.string.areas_ask_sports, R.string.room_state, "spiker", "gunkuran"),
    TRAVEL(CrewArea.LIFE, R.string.areas_travel, R.string.areas_ask_travel, R.string.room_state, "gezgin", "arastirmaci", "ekranci"),
    SOCIAL(CrewArea.WORK, R.string.areas_social, R.string.areas_ask_social, R.string.room_state, "stratejist", "yazar", "gorselci", "yayinci"),
    MAIL(CrewArea.WORK, R.string.areas_mail, R.string.areas_ask_mail, R.string.room_state, "ayiklayici", "yazar", "denetci"),
    CODE(CrewArea.WORK, R.string.areas_code, R.string.areas_ask_code, R.string.room_state, "gelistirici", "sinayan", "denetci"),
    RESEARCH(CrewArea.WORK, R.string.areas_research, R.string.areas_ask_research, R.string.room_state, "arastirmaci", "denetci", "yazar"),
    DOCS(CrewArea.WORK, R.string.areas_docs, R.string.areas_ask_docs, R.string.room_state, "arsivci", "gorselci"),
    PROACTIVE(CrewArea.PROACTIVE, dev.clavent.proactive.R.string.proactive_title, R.string.areas_ask_calendar, R.string.room_state, "bagci", "gececi"),
    ;

    companion object {
        /** No page of their own: what is done there is asked for in the chat. */
        val chatOnly = setOf(TRAVEL, MAIL, CODE, RESEARCH, DOCS)
    }
}

/**
 * One area in two views: the user's own page as it always was, and the crew that works there. The switch hangs under the
 * area's own [title] only, so a page opened from it stays a plain page.
 */
@Composable
internal fun AreaRoom(
    app: ClaventApp,
    room: Room,
    title: String,
    onBack: (() -> Unit)?,
    onCrew: () -> Unit,
    content: @Composable () -> Unit,
) {
    var team by rememberSaveable(room) { mutableStateOf(false) }
    val pages = rememberSaveableStateHolder()
    val bar = remember(title, team) { UnderTitle(title) { RoomSwitch(room, team) { team = it } } }
    CompositionLocalProvider(LocalUnderTitle provides bar) {
        if (!team) {
            pages.SaveableStateProvider(room.name) { content() }
        } else {
            val seen = rememberTeam(app, room)
            BackHandler { team = false }
            Column(Modifier.fillMaxSize()) {
                CpTopBar(title, leading = onBack?.let { back -> { CpIconButton(CpIcons.ArrowBack, stringResource(R.string.back), back, tint = Cp.colors.labelPrimary) } })
                TeamPage(room, seen, System.currentTimeMillis(), onCrew)
            }
        }
    }
}

@Composable
internal fun rememberTeam(
    app: ClaventApp,
    room: Room,
): TeamUi {
    val resumed = rememberResumeCount()
    val seen by produceState(TeamUi(), room, resumed) {
        value =
            withContext(Dispatchers.IO) {
                val all = LedgerData.read(app)
                TeamUi(CrewStore(app.filesDir).state(), room.crew.mapNotNull { id -> all.filter { it.who == id }.maxByOrNull { it.at }?.let { id to it } }.toMap())
            }
    }
    return seen
}

internal data class TeamUi(
    val state: CrewState = CrewState(),
    /** The last thing each one did, from the record; no line is made up for an agent that did nothing. */
    val last: Map<String, LedgerEntry> = emptyMap(),
)

@Composable
internal fun RoomSwitch(
    room: Room,
    team: Boolean,
    onPick: (Boolean) -> Unit,
) = CpSegmented(
    listOf(stringResource(room.own), stringResource(R.string.room_team)),
    if (team) 1 else 0,
    { onPick(it == 1) },
    Modifier.padding(horizontal = Space.page, vertical = Space.xs),
)

@Composable
internal fun TeamPage(
    room: Room,
    ui: TeamUi,
    now: Long,
    onCrew: () -> Unit,
    /** Alanlar scrolls as one page; on its own the list scrolls itself. */
    modifier: Modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Space.page).padding(bottom = Space.xxl),
) {
    val c = Cp.colors
    val context = LocalContext.current
    Column(modifier) {
        room.crew.forEach { id ->
            val words = CREW_WORDS.getValue(id)
            val card = ui.state.card(id)
            val last = ui.last[id]
            Row(
                Modifier.fillMaxWidth().clickable(
                    role = Role.Button,
                    onClickLabel = stringResource(R.string.crew_open_card),
                    onClick = onCrew,
                ).heightIn(min = Space.touch).padding(vertical = Space.md),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.md),
            ) {
                AgentFace(id, FACE_ROW, awake = ui.state.works(id, now))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(words.name), style = MaterialTheme.typography.titleSmall, color = c.labelPrimary)
                    Text(
                        when {
                            card.out -> stringResource(R.string.room_out)
                            card.paused(now) -> stringResource(R.string.crew_resting)
                            else -> card.job ?: stringResource(words.job)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.labelSecondary,
                    )
                    Text(
                        last?.let { stringResource(R.string.room_last, DateUtils.getRelativeTimeSpanString(it.at.toEpochMilli()).toString(), LedgerData.words(it, context.resources)) } ?: stringResource(R.string.room_none),
                        style = MaterialTheme.typography.bodySmall,
                        color = c.labelTertiary,
                    )
                }
            }
            HorizontalDivider(color = c.border)
        }
        Text(stringResource(R.string.room_note), Modifier.padding(top = Space.md), style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
    }
}
