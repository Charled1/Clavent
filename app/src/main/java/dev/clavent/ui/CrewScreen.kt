package dev.clavent.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.chat.describeAgent
import dev.clavent.chat.label
import dev.clavent.crew.AgentFace
import dev.clavent.crew.CREW_WORDS
import dev.clavent.crew.CardSetting
import dev.clavent.crew.FACE_ROW
import dev.clavent.crew.cardSettings
import dev.clavent.engine.Crew
import dev.clavent.engine.CrewAction
import dev.clavent.engine.CrewAgent
import dev.clavent.engine.CrewArea
import dev.clavent.engine.CrewCard
import dev.clavent.engine.CrewRefusal
import dev.clavent.engine.CrewState
import dev.clavent.engine.CrewStore
import dev.clavent.engine.CrewWake
import dev.clavent.engine.DshRoute
import dev.clavent.engine.SubagentTemplateStore
import dev.clavent.ui.settings.SettingsPage
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.SayAsk
import dev.clavent.ui.theme.SayDialog
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalTime
import java.time.ZonedDateTime
import dev.clavent.ui.settings.areaName as settingsAreaName

/** Kadro as the page shows it. */
internal data class CrewUi(
    val state: CrewState,
    val now: Long,
    val futuresOn: Boolean = false,
    /** The user's own agents, by name and the sentence that made them. */
    val own: List<Pair<String, String>> = emptyList(),
    /** Models that may be given to an agent. */
    val models: List<DshRoute> = emptyList(),
    val refused: CrewRefusal? = null,
    val performance: List<dev.clavent.mcp.AgentPerformanceStore.Specialist> = emptyList(),
    /** The technical settings each agent looks after (ADR-0131), by agent. */
    val settings: Map<String, List<CardSetting>> = emptyMap(),
    /** Agents with a change in their area that can go back. */
    val undoable: Set<String> = emptySet(),
    val settingsReadable: Boolean = true,
    /** The tool of every lesson kept from a failure. */
    val lessons: List<String> = emptyList(),
    /** The user's computer, once paired: the agents there stand above the ones here. */
    val pc: dev.clavent.pc.PcState? = null,
)

internal class CrewActs(
    val settings: ((SettingsPage) -> Unit)? = null,
    val directory: (() -> Unit)? = null,
    val control: (String, CrewAction) -> Unit = { _, _ -> },
    val setLimit: (Int?) -> Unit = {},
    /** One setting of an agent: LOCK, UNLOCK or RESTORE. */
    val setting: (String, CrewAction) -> Unit = { _, _ -> },
    val plan: ((String) -> Unit)? = null,
    val openRoom: ((Room) -> Unit)? = null,
    val change: (String, (CrewCard) -> CrewCard) -> Unit = { _, _ -> },
    val create: () -> Unit = {},
    val ownPage: () -> Unit = {},
    val ledger: () -> Unit = {},
    val lessons: () -> Unit = {},
    val pc: () -> Unit = {},
)

@Composable
internal fun CrewScreen(
    app: ClaventApp,
    onSettings: (SettingsPage) -> Unit,
    onDirectory: () -> Unit,
    onPlan: (String) -> Unit,
    onRoom: (Room) -> Unit,
    onNew: () -> Unit,
    onOwn: () -> Unit,
    onLedger: () -> Unit,
    onLessons: () -> Unit,
    onPc: () -> Unit,
) {
    val pc by app.pc.desk.state.collectAsState()
    val store = remember { CrewStore(app.filesDir) }
    val resumed = rememberResumeCount()
    val main by app.settings.dshModel.collectAsState()
    val provider by app.settings.dshProvider.collectAsState()
    val helpers by app.settings.subagentRoute.collectAsState()
    val backups by app.settings.backupRoutes.collectAsState()
    val scope = rememberCoroutineScope()
    var refused by remember { mutableStateOf<CrewRefusal?>(null) }
    var state by remember { mutableStateOf(store.state()) }
    val own by produceState(emptyList<Pair<String, String>>(), resumed) {
        value = withContext(Dispatchers.IO) { SubagentTemplateStore(app.filesDir).userTemplates().map { it.name to it.description.ifBlank { it.instructions.lineSequence().first() } } }
    }
    val performance by produceState<List<dev.clavent.mcp.AgentPerformanceStore.Specialist>>(emptyList(), resumed) {
        value = withContext(Dispatchers.IO) { app.agentPerformance.specialists() }
    }
    val lessons by produceState(emptyList<String>(), resumed) {
        value = withContext(Dispatchers.IO) { app.lessons.all().map { it.tool } }
    }
    val futuresOn = app.futuresSettings.hasCredentials()
    val context = androidx.compose.ui.platform.LocalContext.current
    val desk = app.areaDesk
    var turn by remember { mutableStateOf(0) }
    val settings by produceState(AgentSettingsUi(), resumed, turn) {
        value =
            withContext(Dispatchers.IO) {
                AgentSettingsUi(
                    Crew.all.associate { it.id to context.cardSettings(desk.book, it.id) },
                    Crew.all.map { it.id }.filter(desk::canUndo).toSet(),
                    desk.book.readable(),
                )
            }
    }
    CrewPage(
        CrewUi(
            state, System.currentTimeMillis(), futuresOn, own, (listOfNotNull(DshRoute(provider, main), helpers) + backups).distinct(), refused, performance, settings.rows, settings.undoable, settings.readable, lessons,
            pc.takeIf {
                it.pair != null
            },
        ),
        CrewActs(
            setLimit = { limit ->
                scope.launch {
                    refused = withContext(Dispatchers.IO) { store.setTeamLimit(limit) }
                    state = store.state()
                }
            },
            settings = onSettings,
            directory = onDirectory,
            control = { id, action ->
                val expected = state
                scope.launch {
                    refused =
                        withContext(Dispatchers.IO) {
                            if (action == CrewAction.RESTORE) CrewRefusal.STALE.takeIf { desk.hand.undo(id) != null } else store.control(id, action, expected, app.futuresSettings.hasCredentials())
                        }
                    state = store.state()
                    turn++
                }
            },
            setting = { key, action ->
                scope.launch {
                    refused = withContext(Dispatchers.IO) { CrewRefusal.LOCKED.takeUnless { desk.one(key, action) } }
                    turn++
                }
            },
            plan = onPlan,
            openRoom = onRoom,
            change = { id, edit ->
                scope.launch {
                    refused = withContext(Dispatchers.IO) { store.change(id, app.futuresSettings.hasCredentials(), edit) }
                    state = store.state()
                }
            },
            create = onNew,
            ownPage = onOwn,
            ledger = onLedger,
            lessons = onLessons,
            pc = onPc,
        ),
    )
}

private class AgentSettingsUi(
    val rows: Map<String, List<CardSetting>> = emptyMap(),
    val undoable: Set<String> = emptySet(),
    val readable: Boolean = true,
)

@Composable
internal fun CrewPage(
    ui: CrewUi,
    acts: CrewActs,
) {
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    val context = androidx.compose.ui.platform.LocalContext.current
    val term = query.trim()

    fun matches(a: CrewAgent): Boolean {
        val words = CREW_WORDS.getValue(a.id)
        return term.isEmpty() ||
            listOf(a.id, context.getString(words.name), ui.state.card(a.id).job ?: context.getString(words.job))
                .any { it.contains(term, ignoreCase = true) } ||
            areaOwners.any { (page, owner) -> owner == a.id && context.getString(settingsAreaName(page)).contains(term, true) } ||
            Room.entries.any { a.id in it.crew && context.getString(it.title).contains(term, ignoreCase = true) }
    }
    val on = Crew.all.count { ui.state.works(it.id, ui.now) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = Space.page, vertical = Space.sm)) {
        ui.pc?.let { pc -> item(key = "pc") { dev.clavent.ui.pc.PcDoor(pc, acts.pc) } }
        item(key = "search") {
            androidx.compose.material3.OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                label = { Text(stringResource(R.string.agent_search)) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        acts.directory?.let { open ->
            item(key = "directory") {
                CpButton(stringResource(R.string.agent_directory), open, Modifier.fillMaxWidth(), primary = false)
            }
        }
        item(key = "team-limit") {
            val cap = ui.state.teamCents
            CpButton(
                stringResource(R.string.crew_team_threshold, cap?.toString() ?: stringResource(R.string.crew_spend_none)),
                {
                    acts.setLimit(
                        when (cap) {
                            null -> 50
                            50 -> 100
                            100 -> 500
                            else -> null
                        },
                    )
                },
                Modifier.fillMaxWidth(),
                primary = false,
            )
            Text(stringResource(R.string.crew_spend_detail), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
        }
        item(key = "head") {
            Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text(pluralStringResource(R.plurals.crew_count, on, on), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall, color = Cp.colors.labelPrimary)
                Text(stringResource(R.string.crew_note), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary)
            }
        }
        crewSections.forEach { (area, members) ->
            val visible = members.filter(::matches)
            if (visible.isEmpty()) return@forEach
            item(key = "area-$area") {
                Text(
                    stringResource(areaName(area)),
                    Modifier.padding(top = Space.xl, bottom = Space.xs).semantics { heading() },
                    style = MaterialTheme.typography.titleMedium,
                    color = Cp.colors.labelPrimary,
                )
            }
            items(visible, key = { it.id }) { a -> Member(a, ui, onOpen = { open = a.id }) { acts.change(a.id) { card -> card.copy(out = !card.out, pausedUntil = 0) } } }
        }
        item(key = "own") {
            Column(Modifier.padding(top = Space.xl), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                Text(stringResource(R.string.crew_own), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, color = Cp.colors.labelPrimary)
                ui.own.filter { (name, job) -> name.contains(term, true) || job.contains(term, true) }.forEach { (name, job) ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                        AgentFace(null, FACE_ROW)
                        Column(Modifier.weight(1f).clickable(role = Role.Button, onClick = acts.ownPage).heightIn(min = Space.touch)) {
                            Text(name, style = MaterialTheme.typography.titleSmall, color = Cp.colors.labelPrimary)
                            Text(job, style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary, maxLines = 2)
                        }
                    }
                }
                CpButton(stringResource(R.string.crew_new), acts.create, Modifier.fillMaxWidth())
                Text(stringResource(R.string.crew_new_note), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
            }
        }
    }
    open?.let(Crew::byId)?.let { a -> CardSheet(a, ui, acts) { open = null } }
}

/** Visual grouping only. Preserve the actual area for wake policy and tool limits. */
internal val crewSections =
    listOf(CrewArea.MONEY, CrewArea.LIFE, CrewArea.WORK, CrewArea.CORE).associateWith { section ->
        Crew.all.filter { it.area == section || (section == CrewArea.CORE && it.area == CrewArea.PROACTIVE) }
    }

internal fun areaName(area: CrewArea): Int =
    when (area) {
        CrewArea.CORE -> R.string.crew_area_system
        CrewArea.MONEY -> R.string.crew_area_money
        CrewArea.LIFE -> R.string.crew_area_life
        CrewArea.WORK -> R.string.crew_area_work
        CrewArea.PROACTIVE -> R.string.crew_area_proactive
    }

@Composable
private fun Member(
    a: CrewAgent,
    ui: CrewUi,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
) {
    val card = ui.state.card(a.id)
    val words = CREW_WORDS.getValue(a.id)
    val c = Cp.colors
    Column {
        Row(Modifier.fillMaxWidth().padding(vertical = Space.sm), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
            Row(
                Modifier.weight(1f).clip(Radius.md).clickable(role = Role.Button, onClickLabel = stringResource(R.string.crew_open_card), onClick = onOpen).heightIn(min = Space.touch),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.md),
            ) {
                AgentFace(a.id, FACE_ROW, awake = ui.state.works(a.id, ui.now))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(words.name), style = MaterialTheme.typography.titleSmall, color = c.labelPrimary)
                    Text(
                        if (card.paused(ui.now) && !card.out) stringResource(R.string.crew_resting) else card.job ?: stringResource(words.job),
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.labelSecondary,
                    )
                }
            }
            val held = a.id == CrewStore.RISK && ui.futuresOn && !card.out
            CpButton(stringResource(if (card.out) R.string.crew_add else R.string.crew_remove), onToggle, primary = card.out, enabled = !held)
        }
        HorizontalDivider(color = c.border)
    }
}

/** One agent's card: its job in the user's sentence, what it touches, when it wakes, its limit, its model, a rest. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun CardSheet(
    a: CrewAgent,
    ui: CrewUi,
    acts: CrewActs,
    onClose: () -> Unit,
) = ModalBottomSheet(onDismissRequest = onClose, shape = Radius.sheet, containerColor = Cp.colors.bgLayer2) {
    CrewCardBody(a, ui, acts, onClose)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CrewCardBody(
    a: CrewAgent,
    ui: CrewUi,
    acts: CrewActs,
    onClose: () -> Unit = {},
) {
    val c = Cp.colors
    val card = ui.state.card(a.id)
    val words = CREW_WORDS.getValue(a.id)
    var saying by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.xl).padding(bottom = Space.xl).testTag("crew-card"),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.lg)) {
            AgentFace(a.id, 60.dp, awake = ui.state.works(a.id, ui.now))
            Text(stringResource(words.name), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineSmall, color = c.labelPrimary)
        }
        Fact(R.string.crew_card_job, card.job ?: stringResource(words.job)) { saying = true }
        val context = androidx.compose.ui.platform.LocalContext.current
        var explain by rememberSaveable(a.id) { mutableStateOf(false) }
        acts.plan?.let { talk ->
            val draft = stringResource(R.string.crew_talk_draft, stringResource(words.name))
            CpButton(stringResource(R.string.crew_talk), {
                onClose()
                talk(draft)
            }, Modifier.fillMaxWidth())
        }
        val results = ui.performance.filter { it.id == a.id }.sortedByDescending { it.lastAt }
        results.forEach { result ->
            val date = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(result.lastAt))
            val cost =
                result.costUsd?.let { java.math.BigDecimal.valueOf(it).stripTrailingZeros().toPlainString() + " USD" }
                    ?: stringResource(R.string.crew_cost_unknown)
            Fact(R.string.specialist_results, stringResource(R.string.crew_result_line, result.area, result.verified, result.observations, date, cost))
            if (result.limited) Text(stringResource(R.string.specialist_limited), style = MaterialTheme.typography.bodySmall)
        }
        CpButton(stringResource(R.string.agent_why), { explain = !explain }, Modifier.fillMaxWidth(), primary = false)
        if (explain) Text(context.describeAgent(a.id, ui.state), style = MaterialTheme.typography.bodySmall)
        val locked = a.id in ui.state.locked
        val toggle = if (locked) CrewAction.UNLOCK else CrewAction.LOCK
        CpButton(stringResource(toggle.label()), { acts.control(a.id, toggle) }, Modifier.fillMaxWidth(), primary = false)
        if (!locked && (a.id in ui.state.previous || a.id in ui.undoable)) {
            CpButton(stringResource(R.string.agent_restore), { acts.control(a.id, CrewAction.RESTORE) }, Modifier.fillMaxWidth(), primary = false)
        }
        OwnSettings(ui.settings[a.id].orEmpty(), ui.settingsReadable, acts.setting)
        Fact(R.string.crew_card_touches, stringResource(touches(a.area)))
        if (a.tools.isNotEmpty()) {
            Fact(R.string.crew_role_tools, a.tools.distinct().map { toolName(it) }.sorted().joinToString(", "))
        }
        Fact(R.string.crew_card_wakes, stringResource(wakes(a.wake)))
        Fact(R.string.crew_card_limit, stringResource(limit(a.area)))
        Fact(
            R.string.crew_card_model,
            card.model ?: stringResource(if (a.private) R.string.crew_model_main else R.string.crew_model_common),
        ) { models = !models }
        val cap = card.limitCents
        CpButton(
            stringResource(R.string.crew_spend_threshold, cap?.let { "$it" } ?: stringResource(R.string.crew_spend_none)),
            {
                acts.change(a.id) {
                    it.copy(
                        limitCents =
                            when (it.limitCents) {
                                null -> 10
                                10 -> 50
                                50 -> 100
                                else -> null
                            },
                    )
                }
            },
            Modifier.fillMaxWidth(),
            primary = false,
        )
        Text(stringResource(R.string.crew_spend_detail), style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
        if (models) {
            Column(Modifier.padding(bottom = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                if (a.private) Text(stringResource(R.string.crew_model_private), style = MaterialTheme.typography.bodySmall, color = c.warn)
                CpButton(stringResource(R.string.crew_model_own_none), { acts.change(a.id) { it.copy(provider = null, model = null) } }, Modifier.fillMaxWidth(), primary = false)
                ui.models.forEach {
                        m ->
                    CpButton(
                        m.model,
                        { acts.change(a.id) { it.copy(provider = m.provider, model = m.model) } },
                        Modifier.fillMaxWidth(),
                        primary = card.model == m.model && card.provider == m.provider,
                    )
                }
            }
        }
        acts.plan?.let { plan ->
            planRooms(a.id, ui.state.works(a.id, ui.now)).forEach { room ->
                val draft = stringResource(R.string.crew_plan_request, stringResource(words.name), stringResource(room.title), stringResource(room.planText))
                CpButton(
                    stringResource(R.string.crew_plan_button, stringResource(room.title)),
                    {
                        onClose()
                        plan(draft)
                    },
                    Modifier.fillMaxWidth(),
                    primary = false,
                )
            }
        }
        acts.settings?.let { settings ->
            areaOwners.filterValues { it == a.id }.keys.forEach { page ->
                CpButton(
                    stringResource(R.string.agent_manage_area, stringResource(settingsAreaName(page))),
                    {
                        onClose()
                        settings(page)
                    },
                    Modifier.fillMaxWidth(),
                    primary = false,
                )
            }
        }
        acts.openRoom?.let { openRoom ->
            roomsForAgent(a.id).forEach { room ->
                CpButton(
                    stringResource(room.title),
                    {
                        onClose()
                        openRoom(room)
                    },
                    Modifier.fillMaxWidth(),
                    primary = false,
                )
            }
        }
        val learned = ui.lessons.count { it in a.tools }
        if (learned > 0) {
            Fact(R.string.crew_learned, pluralStringResource(R.plurals.crew_lessons, learned, learned)) {
                onClose()
                acts.lessons()
            }
        }
        Fact(R.string.crew_card_last, stringResource(R.string.crew_card_last_go)) {
            onClose()
            acts.ledger()
        }
        if (a.id == CrewStore.RISK && ui.futuresOn) {
            Text(stringResource(R.string.crew_risk_held), Modifier.padding(top = Space.md), style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
        } else {
            Text(stringResource(R.string.crew_rest), Modifier.padding(top = Space.md, bottom = Space.sm), style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
            if (card.paused(ui.now)) {
                CpButton(stringResource(R.string.crew_wake), { acts.change(a.id) { it.copy(pausedUntil = 0) } }, Modifier.fillMaxWidth())
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    CpButton(stringResource(R.string.crew_rest_hour), { acts.change(a.id) { it.copy(pausedUntil = ui.now + HOUR) } }, primary = false)
                    CpButton(stringResource(R.string.crew_rest_tomorrow), { acts.change(a.id) { it.copy(pausedUntil = tomorrow()) } }, primary = false)
                    CpButton(stringResource(R.string.crew_rest_open), { acts.change(a.id) { it.copy(pausedUntil = CrewCard.FOREVER) } }, primary = false)
                }
            }
        }
        if (ui.refused != null) Text(stringResource(R.string.crew_not_saved), Modifier.padding(top = Space.sm), style = MaterialTheme.typography.bodySmall, color = c.error)
    }
    if (saying) {
        val title = stringResource(R.string.crew_say_job)
        SayDialog(SayAsk(title, title, stringResource(R.string.dialog_save), card.job ?: stringResource(words.job)), { saying = false }) { text ->
            saying = false
            acts.change(a.id) { it.copy(job = text) }
            null
        }
    }
}

private const val HOUR = 3_600_000L

/** Seven in the morning: the crew rests the night as well. */
private fun tomorrow(): Long = ZonedDateTime.now().let { it.toLocalDate().plusDays(1).atTime(LocalTime.of(MORNING, 0)).atZone(it.zone) }.toInstant().toEpochMilli()

private const val MORNING = 7

/** The settings the agent looks after itself: what stands, why, and the user's word over each one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OwnSettings(
    rows: List<CardSetting>,
    readable: Boolean,
    act: (String, CrewAction) -> Unit,
) {
    if (rows.isEmpty()) return
    val c = Cp.colors
    var shown by rememberSaveable { mutableStateOf(false) }
    Fact(R.string.aset_section, stringResource(R.string.aset_section_go, rows.size)) { shown = !shown }
    if (!shown) return
    if (!readable) Text(stringResource(R.string.aset_none), style = MaterialTheme.typography.bodySmall, color = c.error)
    rows.forEach { row ->
        Column(Modifier.fillMaxWidth().padding(vertical = Space.sm).testTag("setting-${row.key}")) {
            Text(row.line, style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
            row.why?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.labelSecondary) }
            if (readable) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    val lock = if (row.locked) CrewAction.UNLOCK else CrewAction.LOCK
                    CpButton(stringResource(lock.label()), { act(row.key, lock) }, primary = false)
                    if (row.undoable) CpButton(stringResource(R.string.agent_restore), { act(row.key, CrewAction.RESTORE) }, primary = false)
                }
            }
        }
        HorizontalDivider(color = c.border)
    }
}

@Composable
private fun Fact(
    label: Int,
    value: String,
    onClick: (() -> Unit)? = null,
) {
    val c = Cp.colors
    Column(
        Modifier.fillMaxWidth().then(if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)).heightIn(min = Space.touch).padding(vertical = Space.sm),
    ) {
        Text(stringResource(label), style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
        Text(if (onClick == null) value else "$value  ›", style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
    }
    HorizontalDivider(color = c.border)
}

private fun touches(area: CrewArea) =
    when (area) {
        CrewArea.CORE -> R.string.crew_touch_core
        CrewArea.MONEY -> R.string.crew_touch_money
        CrewArea.LIFE -> R.string.crew_touch_life
        CrewArea.WORK -> R.string.crew_touch_work
        CrewArea.PROACTIVE -> R.string.crew_touch_proactive
    }

private fun limit(area: CrewArea) =
    when (area) {
        CrewArea.CORE -> R.string.crew_limit_core
        CrewArea.MONEY -> R.string.crew_limit_money
        CrewArea.LIFE -> R.string.crew_limit_life
        CrewArea.WORK -> R.string.crew_limit_work
        CrewArea.PROACTIVE -> R.string.crew_limit_proactive
    }

private fun wakes(wake: CrewWake) =
    when (wake) {
        CrewWake.CALLED -> R.string.crew_wake_called
        CrewWake.MARKET -> R.string.crew_wake_market
        CrewWake.REMINDERS -> R.string.crew_wake_reminders
        CrewWake.NIGHT -> R.string.crew_wake_night
        CrewWake.POSTING -> R.string.crew_wake_posting
        CrewWake.MAIL -> R.string.crew_wake_mail
    }
