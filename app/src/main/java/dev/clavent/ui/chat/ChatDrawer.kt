package dev.clavent.ui.chat

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.assistant.VoiceModeActivity
import dev.clavent.browser.BrowserActivity
import dev.clavent.chat.ChatHistory
import dev.clavent.chat.ChatRun
import dev.clavent.chat.DrawerRow
import dev.clavent.chat.ProjectStore
import dev.clavent.chat.drawerRows
import dev.clavent.chat.matchesQuery
import dev.clavent.chat.shelve
import dev.clavent.diag.DiagLog
import dev.clavent.engine.CrewStore
import dev.clavent.engine.StartArea
import dev.clavent.ui.ago
import dev.clavent.ui.home.AreaHue
import dev.clavent.ui.home.rememberAreaLines
import dev.clavent.ui.label
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpSearchField
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.SayAsk
import dev.clavent.ui.theme.SayDialog
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.StateDot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import dev.clavent.proactive.R as PR

/**
 * The app's main navigation: the areas round the personal agent, the other destinations, then the chat list (running chats first, then saved
 * ones with relative time and a ⋯ menu). [open] reloads the list each time the drawer opens.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChatDrawerContent(
    app: ClaventApp,
    open: Boolean,
    onNavigate: (Destination) -> Unit,
    onClose: () -> Unit,
    onOpenTraces: () -> Unit = {},
    onNotebook: () -> Unit = {},
    /** The Menü page: every place in the open, scrolling with the chats, instead of the orbit of the side drawer. */
    page: Boolean = false,
    onInvest: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val listingState by app.chat.history.listingState.collectAsState()
    var showArchive by remember { mutableStateOf(false) }
    // Null until they are read: a chat of a project must not flash up among the others.
    var projectList by remember { mutableStateOf<List<ProjectStore.Project>?>(null) }
    val projects = projectList.orEmpty()
    var openProject by rememberSaveable { mutableStateOf<String?>(null) }
    var newProject by remember { mutableStateOf(false) }
    var removeProject by remember { mutableStateOf<ProjectStore.Project?>(null) }

    // The personal agent has its own place on top of the list.
    val main = app.chat.mainSession
    var pending by remember { mutableStateOf(emptySet<String>()) }
    val entries = listingState?.first.orEmpty().filter { it.id != main }
    val pendingRows = listingState?.first.orEmpty().filter { it.id in pending }.distinctBy { it.id }
    val loaded = listingState != null
    val shelves =
        remember(listingState, projectList, main, pending) {
            shelve(entries.filterNot { it.id in pending }, listingState?.second.orEmpty(), projectList?.map { it.slug }?.toSet())
        }
    val archived = shelves.looseArchived

    fun refresh() =
        scope.launch {
            timedListingStage("listing") { app.chat.history.listing() }
            timedListingStage("projects") {
                projectList = app.projects.list()
            }
        }
    LaunchedEffect(open) {
        if (open) {
            // The chat in front is found where it belongs.
            app.chat.currentProject()?.let { openProject = it }
            val active = app.chat.runs.value.filter { it.busy.value }.mapNotNull { it.sessionId }.toSet()
            pending = withContext(Dispatchers.IO) { app.chat.turnInFlight.due(System.currentTimeMillis(), active) }
            refresh()
        }
    }
    val current = app.chat.currentSession()
    val runs by app.chat.runs.collectAsState()
    val currentRun by app.chat.current.collectAsState()
    val futuresOpen by app.settings.futuresOpen.collectAsState()
    val background = remember(open, runs, currentRun) { runs.filter { it !== currentRun && it.busy.value } }
    val busyIds = background.mapNotNull { it.sessionId }.toSet()
    val now = remember(open) { System.currentTimeMillis() }
    val zone = remember { ZoneId.systemDefault() }

    var query by rememberSaveable { mutableStateOf("") }
    var inSearch by remember { mutableStateOf(false) }
    // The keyboard takes half of the drawer: while a chat is looked for, only the search and what it found stay.
    val searching = query.isNotBlank() || (inSearch && WindowInsets.isImeVisible)

    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = Space.md, vertical = Space.lg)) {
        val areas: @Composable () -> Unit = {
            val proactiveCards by app.proactiveFeed.cards.collectAsState()
            val unseen = remember(proactiveCards) { proactiveCards.count { !it.seen } }
            val runningTask by app.tasks.running.collectAsState()
            val lines = rememberAreaLines(app, open)
            val tasks by app.tasks.tasks.collectAsState()
            val goalsMenu by app.settings.goals.menu.collectAsState()
            val browserCtx = LocalContext.current
            val all =
                listOfNotNull(
                    DrawerPlace(
                        CpIcons.Candles,
                        stringResource(R.string.nav_futures),
                        AreaHue.GREEN,
                        lines["futures"] ?: stringResource(R.string.areas_futures_off).takeUnless { futuresOpen },
                        area = StartArea.FUTURES,
                    ) {
                        onNavigate(Destination.FUTURES)
                    },
                    DrawerPlace(CpIcons.Heart, stringResource(R.string.settings_health), AreaHue.PINK, lines["health"], area = StartArea.HEALTH) { onNavigate(Destination.HEALTH) },
                    DrawerPlace(
                        CpIcons.Wallet,
                        stringResource(R.string.nav_budget),
                        AreaHue.VIOLET,
                        lines["budget"],
                        area = StartArea.BUDGET,
                    ) { onNavigate(Destination.BUDGET) },
                    DrawerPlace(
                        CpIcons.Clock,
                        stringResource(R.string.tile_tasks),
                        AreaHue.BLUE,
                        if (runningTask != null) {
                            stringResource(R.string.tile_running)
                        } else {
                            tasks.count { it.enabled }.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.day_task_count, it, it) }
                        },
                    ) { onNavigate(Destination.AUTOMATION) },
                    DrawerPlace(CpIcons.Ball, stringResource(R.string.sports_title), AreaHue.AMBER, lines["sports"], later = true) { onNavigate(Destination.SPORTS) },
                    // Hedefler has its own place; the user may keep it under Proaktif instead.
                    if (goalsMenu) DrawerPlace(CpIcons.ListChecks, stringResource(R.string.goals_title), AreaHue.GREEN, lines["goals"], later = true) { onNavigate(Destination.GOALS) } else null,
                )
            val more =
                listOfNotNull(
                    DrawerPlace(CpIcons.Bell, stringResource(PR.string.proactive_title), AreaHue.PINK, badge = unseen) { onNavigate(Destination.PROACTIVE) },
                    DrawerPlace(CpIcons.Database, stringResource(R.string.nav_memory), AreaHue.BLUE) { onNavigate(Destination.MEMORY) },
                    DrawerPlace(CpIcons.List, stringResource(R.string.tile_lists), AreaHue.VIOLET) { onNavigate(Destination.CHECKLISTS) },
                    DrawerPlace(CpIcons.Notebook, stringResource(R.string.page_notes), AreaHue.AMBER, onClick = onNotebook),
                    DrawerPlace(CpIcons.Chart, stringResource(R.string.nav_traces), AreaHue.GREEN) {
                        if (!page) onClose()
                        onOpenTraces()
                    },
                    DrawerPlace(CpIcons.Mic, stringResource(R.string.clavent_live), AreaHue.PINK) {
                        if (!page) onClose()
                        browserCtx.startActivity(VoiceModeActivity.live(browserCtx))
                    },
                    DrawerPlace(CpIcons.Layers, stringResource(R.string.apps_title), AreaHue.GREEN) { onNavigate(Destination.APPS) },
                    if (page) DrawerPlace(CpIcons.Wallet, stringResource(R.string.nav_invest), AreaHue.GREEN, area = StartArea.INVEST, onClick = onInvest) else null,
                    DrawerPlace(CpIcons.Bulb, stringResource(R.string.opp_title), AreaHue.AMBER) { onNavigate(Destination.OPPORTUNITY) },
                    DrawerPlace(CpIcons.Share, stringResource(R.string.sm_title), AreaHue.PINK, lines["social"], area = StartArea.SOCIAL) { onNavigate(Destination.SOCIAL) },
                    // The in-app browser (M-2): sign in here and the agent can use those sites too.
                    DrawerPlace(CpIcons.Globe, stringResource(R.string.nav_browser), AreaHue.BLUE) {
                        if (!page) onClose()
                        browserCtx.startActivity(BrowserActivity.intent(browserCtx, null))
                    },
                    // Once there is a project they stand above the chats, with their own way to a new one.
                    if (projects.isEmpty()) DrawerPlace(CpIcons.Plus, stringResource(R.string.projects_new), AreaHue.VIOLET) { newProject = true } else null,
                )
            if (page) {
                val asks = attentionCards(app).count { it.pending }
                val agent =
                    DrawerPlace(CpIcons.Chat, stringResource(R.string.thread_personal_agent), AreaHue.VIOLET, badge = asks) {
                        app.chat.openMain()
                        onClose()
                    }
                val picked = remember(open) { CrewStore(browserCtx.filesDir).state() }
                val (first, waiting) = menuOrder(all, picked)
                val pc by app.pc.desk.state.collectAsState()
                Column {
                    AreasDoor { onNavigate(Destination.AREAS) }
                    if (pc.pair != null) dev.clavent.ui.pc.PcDoor(pc) { onNavigate(Destination.PC) }
                    MenuPlaces(first, waiting + more + agent)
                }
            } else {
                DrawerOrbit(all, attentionCards(app).count { it.pending }, app.chat.isPersonal(currentRun)) {
                    app.chat.openMain()
                    onClose()
                }
                // User 2026-12-06: the tiles took the space the chats need. What is used less stays folded; the choice is kept.
                val uiPrefs = remember { app.getSharedPreferences("settings", Context.MODE_PRIVATE) }
                var moreOpen by remember { mutableStateOf(uiPrefs.getBoolean("drawer_more_open", false)) }
                DrawerMore(more, moreOpen) {
                    moreOpen = it
                    uiPrefs.edit().putBoolean("drawer_more_open", it).apply()
                }
            }

            // Report §4.8: a corrupt projects.json is preserved and (when possible) restored — say so once.
            val projectNotice by app.projects.corruption.collectAsState()
            projectNotice?.let { notice ->
                Text(
                    stringResource(
                        if (notice.restoredFromBackup) R.string.auto_corrupt_restored else R.string.auto_corrupt_lost,
                        notice.fileName,
                        notice.preservedName,
                    ),
                    color = Cp.colors.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = Space.sm),
                )
                TextButton(onClick = { app.projects.acknowledgeCorruption() }) {
                    Text(stringResource(R.string.auto_corrupt_dismiss))
                }
            }
        }
        if (!searching && !page) areas()

        val systemLabel = stringResource(R.string.history_system_chat)
        val shown =
            remember(entries, shelves, query, systemLabel) {
                if (query.isBlank()) shelves.loose else entries.filter { matchesQuery(it, query, systemLabel) }
            }
        // Runs of one automation task fold into one row (user 2026-11-29); a search shows every match flat.
        val tasks by app.tasks.tasks.collectAsState()
        // Futures scans and learning runs carry no task id: they fold under the title they are saved with.
        val scanTitle = stringResource(R.string.futures_scan_title)
        val learnTitle = stringResource(R.string.futures_learning_title)
        val taskNames = remember(tasks, scanTitle, learnTitle) { tasks.map { it.name }.toSet() + scanTitle + learnTitle }
        var openGroups by remember { mutableStateOf(emptySet<String>()) }
        val rows =
            remember(shown, openGroups, taskNames, query) {
                if (query.isBlank()) drawerRows(shown, openGroups, taskNames) else shown.map { DrawerRow.Chat(it) }
            }
        var menuFor by remember { mutableStateOf<String?>(null) }
        var renaming by remember { mutableStateOf<ChatHistory.Entry?>(null) }
        var deleting by remember { mutableStateOf<ChatHistory.Entry?>(null) }
        val headed = remember(rows, now) { dayHeads(rows, now, zone) }
        val openChat = { e: ChatHistory.Entry ->
            scope.launch {
                if (shelves.isArchived(e)) withContext(Dispatchers.IO) { app.chat.history.unarchive(e.id) }
                app.chat.open(e.id)
                onClose()
            }
            Unit
        }
        val chatRow: @Composable (ChatHistory.Entry, Boolean, Boolean) -> Unit = { e, indent, withProject ->
            Box(Modifier.padding(start = if (indent) Space.lg else 0.dp)) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp)
                        .clip(Radius.md)
                        .background(if (e.id == current) Cp.colors.bgModule else Color.Transparent)
                        .combinedClickable(
                            onClick = {
                                openChat(e)
                            },
                            onLongClick = { menuFor = e.id },
                            onLongClickLabel = stringResource(R.string.history_actions),
                        )
                        .padding(start = Space.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.sm),
                ) {
                    if (e.id in busyIds) StateDot(Cp.colors.info)
                    if (e.pinned) Icon(CpIcons.Pin, null, Modifier.size(14.dp), tint = Cp.colors.accent)
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (e.system) stringResource(R.string.history_system_chat) else e.title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (e.system) Cp.colors.labelSecondary else Cp.colors.labelPrimary,
                        )
                        val home = if (withProject) projects.firstOrNull { it.slug == e.project } else null
                        if (home != null) Text(home.name, style = MaterialTheme.typography.labelSmall, color = Cp.colors.labelTertiary)
                    }
                    Text(
                        ago(e.modified, now, zone).label(),
                        style = MaterialTheme.typography.labelSmall,
                        color = Cp.colors.labelTertiary,
                    )
                    CpIconButton(
                        CpIcons.MoreVertical,
                        stringResource(R.string.history_actions),
                        { menuFor = e.id },
                        tint = Cp.colors.labelTertiary,
                    )
                }
                DropdownMenu(expanded = menuFor == e.id, onDismissRequest = { menuFor = null }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.history_rename)) }, onClick = {
                        menuFor = null
                        renaming = e
                    })
                    DropdownMenuItem(
                        text = { Text(stringResource(if (e.pinned) R.string.history_unpin else R.string.history_pin)) },
                        onClick = {
                            menuFor = null
                            scope.launch {
                                withContext(Dispatchers.IO) { app.chat.history.setPinned(e.id, !e.pinned) }
                                refresh()
                            }
                        },
                    )
                    DropdownMenuItem(text = { Text(stringResource(R.string.history_delete), color = Cp.colors.error) }, onClick = {
                        menuFor = null
                        deleting = e
                    })
                }
            }
        }
        LazyColumn(Modifier.weight(1f)) {
            if (query.isBlank() && pendingRows.isNotEmpty()) {
                item {
                    Column {
                        Text(stringResource(R.string.turn_pending_chats), style = MaterialTheme.typography.labelLarge)
                        pendingRows.forEach { chatRow(it, false, false) }
                    }
                }
            }
            if (!searching) {
                if (page) item(key = "places", contentType = "places") { Column { areas() } }
                // There from the start, even empty: put in later it would stand above the edge, scrolled out of sight.
                item(key = "projects", contentType = "projects") {
                    if (projects.isNotEmpty()) {
                        ProjectSection(
                            projects,
                            shelves.inProjects.mapValues { it.value.size },
                            openProject,
                            onPick = { slug -> openProject = if (openProject == slug) null else slug },
                            onNew = { newProject = true },
                            onRemove = { removeProject = it },
                            onChatHere = { slug ->
                                app.chat.newChat()
                                app.chat.setProject(slug)
                                onClose()
                            },
                        ) { slug -> shelves.inProjects[slug].orEmpty().forEach { chatRow(it, true, false) } }
                    }
                }
                item(key = "head", contentType = "head") {
                    Column {
                        ChatsHead {
                            app.chat.newChat()
                            onClose()
                        }
                        RunningChats(background) { r ->
                            app.chat.focus(r)
                            onClose()
                        }
                    }
                }
            }
            if (loaded && shown.isEmpty()) {
                item(key = "none", contentType = "none") {
                    val none =
                        when {
                            entries.isEmpty() -> R.string.history_empty
                            query.isBlank() -> R.string.history_all_in_projects
                            else -> R.string.history_no_match
                        }
                    Text(
                        stringResource(none),
                        Modifier.padding(Space.sm),
                        style = MaterialTheme.typography.bodySmall,
                        color = Cp.colors.labelTertiary,
                    )
                }
            }
            items(
                rows,
                key = { r -> if (r is DrawerRow.Group) "group:${r.key}" else (r as DrawerRow.Chat).entry.id },
            ) { row ->
                Column {
                    headed[row]?.let { DayHead(it) }
                    if (row is DrawerRow.Group) {
                        val toggle = stringResource(if (row.expanded) R.string.history_group_close else R.string.history_group_open)
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(Radius.md)
                                .combinedClickable(onClickLabel = toggle, onClick = {
                                    openGroups = if (row.expanded) openGroups - row.key else openGroups + row.key
                                })
                                .padding(horizontal = Space.sm),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Space.sm),
                        ) {
                            Icon(if (row.expanded) CpIcons.ChevronDown else CpIcons.ChevronRight, null, Modifier.size(16.dp), tint = Cp.colors.labelTertiary)
                            Text(
                                row.title,
                                Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium,
                                color = Cp.colors.labelPrimary,
                            )
                            Text(
                                row.count.toString(),
                                Modifier.clip(Radius.sm).background(Cp.colors.bgModule).padding(horizontal = Space.sm, vertical = Space.xxs),
                                style = MaterialTheme.typography.labelSmall,
                                color = Cp.colors.labelSecondary,
                            )
                            Text(ago(row.modified, now, zone).label(), style = MaterialTheme.typography.labelSmall, color = Cp.colors.labelTertiary)
                        }
                    } else {
                        chatRow((row as DrawerRow.Chat).entry, row.inGroup, query.isNotBlank())
                    }
                }
            }
            // Chats idle for 30 days sit here; opening one takes it out of the archive.
            if (archived.isNotEmpty()) {
                item(key = "archive", contentType = "archive") {
                    Column(Modifier.fillMaxWidth().padding(top = Space.md)) {
                        Text(
                            stringResource(R.string.history_archive, archived.size),
                            Modifier.fillMaxWidth().heightIn(min = Space.touch).clip(Radius.md)
                                .clickable(role = Role.Button) { showArchive = !showArchive }
                                .padding(horizontal = Space.sm, vertical = Space.sm),
                            style = MaterialTheme.typography.labelLarge,
                            color = Cp.colors.labelSecondary,
                        )
                        if (showArchive) {
                            archived.forEach { a ->
                                Text(
                                    if (a.system) stringResource(R.string.history_system_chat) else a.title,
                                    Modifier.fillMaxWidth().heightIn(min = Space.touch).clip(Radius.md)
                                        .clickable { openChat(a) }
                                        .padding(start = Space.lg, top = Space.sm, bottom = Space.sm),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Cp.colors.labelSecondary,
                                )
                            }
                        }
                    }
                }
            }
        }

        // At the bottom, where the thumb is: what was found stands above it.
        Row(Modifier.fillMaxWidth().padding(top = Space.sm), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            CpSearchField(query, { query = it }, stringResource(R.string.history_search), Modifier.weight(1f).onFocusChanged { inSearch = it.hasFocus })
            if (!searching) {
                CpIconButton(
                    CpIcons.Sliders,
                    stringResource(R.string.tab_settings),
                    { onNavigate(Destination.SETTINGS) },
                    tint = Cp.colors.labelPrimary,
                )
            }
        }

        renaming?.let { e ->
            val title = stringResource(R.string.history_rename)
            SayDialog(SayAsk(title, title, stringResource(R.string.dialog_save), e.title), { renaming = null }) { name ->
                renaming = null
                scope.launch {
                    withContext(Dispatchers.IO) { app.chat.history.rename(e.id, name) }
                    refresh()
                }
                null
            }
        }
        deleting?.let { e ->
            AlertDialog(
                onDismissRequest = { deleting = null },
                title = { Text(stringResource(R.string.history_delete_q)) },
                text = { Text(if (e.system) stringResource(R.string.history_system_chat) else e.title) },
                confirmButton = {
                    TextButton(onClick = {
                        app.chat.delete(e.id)
                        // history.delete drops the row from the listing flow; nothing to edit locally.
                        deleting = null
                    }) { Text(stringResource(R.string.history_delete), color = Cp.colors.error) }
                },
                dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.dialog_cancel)) } },
            )
        }
    }
    if (newProject) {
        ProjectNameDialog(onDismiss = { newProject = false }) { name ->
            newProject = false
            scope.launch {
                withContext(Dispatchers.IO) { app.projects.create(name) }
                refresh()
            }
        }
    }
    removeProject?.let { p ->
        AlertDialog(
            onDismissRequest = { removeProject = null },
            title = { Text(stringResource(R.string.projects_remove)) },
            text = { Text(stringResource(R.string.projects_remove_desc, p.name)) },
            confirmButton = {
                TextButton(onClick = {
                    removeProject = null
                    if (openProject == p.slug) openProject = null
                    if (app.chat.currentProject() == p.slug) app.chat.setProject(null)
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            app.projects.remove(p.slug)
                            app.chat.history.dropProject(p.slug)
                        }
                        refresh()
                    }
                }) { Text(stringResource(R.string.projects_remove)) }
            },
            dismissButton = { TextButton(onClick = { removeProject = null }) { Text(stringResource(R.string.dialog_cancel)) } },
        )
    }
}

/** Chats that are working while another one is in front. */
@Composable
private fun RunningChats(
    runs: List<ChatRun>,
    onOpen: (ChatRun) -> Unit,
) {
    if (runs.isEmpty()) return
    Text(
        stringResource(R.string.history_running),
        Modifier.padding(start = Space.sm, top = Space.sm),
        style = MaterialTheme.typography.labelMedium,
        color = Cp.colors.labelTertiary,
    )
    runs.forEach { r ->
        Row(
            Modifier.fillMaxWidth().heightIn(min = Space.touch).clip(Radius.md).clickable { onOpen(r) }.padding(horizontal = Space.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            StateDot(Cp.colors.info)
            Text(
                r.title.ifBlank {
                    stringResource(R.string.chat_new)
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** Under which heading a chat stands. */
internal enum class ChatDay(val label: Int) {
    PINNED(R.string.history_day_pinned),
    TODAY(R.string.thread_today),
    YESTERDAY(R.string.history_day_yesterday),
    WEEK(R.string.history_day_week),
    OLDER(R.string.history_day_older),
}

/** The rows that begin a new heading. */
internal fun dayHeads(
    rows: List<DrawerRow>,
    now: Long,
    zone: ZoneId,
): Map<DrawerRow, ChatDay> {
    fun day(at: Long) = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val today = day(now)
    var last: ChatDay? = null
    return buildMap {
        rows.forEach { row ->
            val chat = row as? DrawerRow.Chat
            if (chat?.inGroup == true) return@forEach
            val then = day(chat?.entry?.modified ?: (row as DrawerRow.Group).modified)
            val head =
                when {
                    chat?.entry?.pinned == true -> ChatDay.PINNED
                    !then.isBefore(today) -> ChatDay.TODAY
                    then == today.minusDays(1) -> ChatDay.YESTERDAY
                    then.isAfter(today.minusDays(DAYS_IN_WEEK)) -> ChatDay.WEEK
                    else -> ChatDay.OLDER
                }
            if (head != last) put(row, head)
            last = head
        }
    }
}

private const val DAYS_IN_WEEK = 7L

@Composable
private fun DayHead(day: ChatDay) {
    Text(
        stringResource(day.label),
        Modifier.padding(start = Space.sm, top = Space.md, bottom = Space.xs),
        style = MaterialTheme.typography.labelLarge,
        color = Cp.colors.accentText,
    )
}

/** Runs one drawer-open stage off the main thread and logs its duration (counts and milliseconds only). */
private suspend fun timedListingStage(
    stage: String,
    block: suspend () -> Unit,
) {
    val started = System.currentTimeMillis()
    withContext(Dispatchers.IO) { block() }
    DiagLog.log("chatlist", "$stage ${System.currentTimeMillis() - started}ms")
}
