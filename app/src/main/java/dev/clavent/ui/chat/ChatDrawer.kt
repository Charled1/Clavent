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
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.assistant.VoiceModeActivity
import dev.clavent.browser.BrowserActivity
import dev.clavent.chat.ChatHistory
import dev.clavent.chat.DrawerRow
import dev.clavent.chat.ProjectStore
import dev.clavent.chat.drawerRows
import dev.clavent.chat.matchesQuery
import dev.clavent.diag.DiagLog
import dev.clavent.quick.ClaventMascotView
import dev.clavent.ui.ago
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
 * The app's main navigation: new chat, the other destinations, then the chat list (running chats first, then saved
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
) {
    val scope = rememberCoroutineScope()
    val listingState by app.chat.history.listingState.collectAsState()
    val archived = listingState?.second ?: emptyList()
    var showArchive by remember { mutableStateOf(false) }
    // Tasarım 5 · çekmece A: projects under the area tiles; a tap shows that project's chats.
    var projects by remember { mutableStateOf<List<ProjectStore.Project>>(emptyList()) }
    var projectCounts by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var projectFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var newProject by remember { mutableStateOf(false) }
    var removeProject by remember { mutableStateOf<ProjectStore.Project?>(null) }

    // The personal agent has its own place on top of the list.
    val main = app.chat.mainSession
    val entries = listingState?.first.orEmpty().filter { it.id != main }
    val loaded = listingState != null

    fun refresh() =
        scope.launch {
            timedListingStage("listing") { app.chat.history.listing() }
            timedListingStage("projects") {
                projects = app.projects.list()
            }
            timedListingStage("counts") { projectCounts = app.chat.history.projectCounts() }
        }
    LaunchedEffect(open) { if (open) refresh() }
    val current = app.chat.currentSession()
    val runs by app.chat.runs.collectAsState()
    val currentRun by app.chat.current.collectAsState()
    val background = remember(open, runs, currentRun) { runs.filter { it !== currentRun && it.busy.value } }
    val busyIds = background.mapNotNull { it.sessionId }.toSet()
    val now = remember(open) { System.currentTimeMillis() }
    val zone = remember { ZoneId.systemDefault() }

    var query by rememberSaveable { mutableStateOf("") }
    var inSearch by remember { mutableStateOf(false) }
    // The keyboard takes half of the drawer: while a chat is looked for, only the search and what it found stay.
    val searching = query.isNotBlank() || (inSearch && WindowInsets.isImeVisible)

    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = Space.md, vertical = Space.lg)) {
        if (!searching) {
            Row(Modifier.fillMaxWidth().padding(start = Space.sm), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.history_title),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.headlineSmall,
                    color = Cp.colors.labelPrimary,
                )
                CpIconButton(CpIcons.Plus, stringResource(R.string.chat_new), {
                    app.chat.newChat()
                    onClose()
                }, tint = Cp.colors.accentText)
            }
            AgentRow(attentionCards(app).count { it.pending }, app.chat.isPersonal(currentRun)) {
                app.chat.openMain()
                onClose()
            }
            // Design plan Faz 1: the app's own areas as tiles with a live value; a badge means something waits there.
            val proactiveCards by app.proactiveFeed.cards.collectAsState()
            val unseen = remember(proactiveCards) { proactiveCards.count { !it.seen } }
            val runningTask by app.tasks.running.collectAsState()
            val facts by produceState(DayFacts(), open) {
                if (open) value = withContext(Dispatchers.IO) { DayFacts.read(app) }
            }
            val goalsMenu by app.settings.goals.menu.collectAsState()
            val browserCtx = LocalContext.current
            val tiles =
                listOfNotNull(
                    Tile(
                        CpIcons.Wallet,
                        stringResource(R.string.nav_budget),
                        listOfNotNull(facts.mainMoney?.let { stringResource(R.string.mm_widget, it) }, facts.budgetLeft).joinToString(" · ").ifEmpty { null },
                        0,
                    ) { onNavigate(Destination.BUDGET) },
                    Tile(
                        CpIcons.ArrowUp,
                        stringResource(R.string.nav_futures),
                        facts.openPositions.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.day_positions, it, it) },
                        0,
                    ) { onNavigate(Destination.FUTURES) },
                    Tile(CpIcons.Chart, stringResource(R.string.settings_health), facts.pressure, 0) { onNavigate(Destination.HEALTH) },
                    Tile(CpIcons.Ball, stringResource(R.string.sports_title), null, 0) { onNavigate(Destination.SPORTS) },
                    // Hedefler has its own tile; the user may keep it under Proaktif instead.
                    if (goalsMenu) Tile(CpIcons.ListChecks, stringResource(R.string.goals_title), null, 0) { onNavigate(Destination.GOALS) } else null,
                    Tile(CpIcons.Bulb, stringResource(R.string.opp_title), null, 0) { onNavigate(Destination.OPPORTUNITY) },
                    Tile(CpIcons.Grid, stringResource(R.string.apps_title), null, 0) { onNavigate(Destination.APPS) },
                    Tile(CpIcons.Mic, stringResource(R.string.clavent_live), null, 0) {
                        onClose()
                        browserCtx.startActivity(VoiceModeActivity.live(browserCtx))
                    },
                    Tile(
                        CpIcons.Clock,
                        stringResource(R.string.tile_tasks),
                        if (runningTask != null) {
                            stringResource(R.string.tile_running)
                        } else {
                            facts.tasks.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.day_task_count, it, it) }
                        },
                        if (runningTask != null) 1 else 0,
                    ) { onNavigate(Destination.AUTOMATION) },
                    Tile(CpIcons.Bell, stringResource(PR.string.proactive_title), null, unseen) { onNavigate(Destination.PROACTIVE) },
                    Tile(CpIcons.Notebook, stringResource(R.string.nav_memory), null, 0) { onNavigate(Destination.MEMORY) },
                    Tile(CpIcons.Check, stringResource(R.string.tile_lists), null, 0) { onNavigate(Destination.CHECKLISTS) },
                    // The in-app browser (M-2): sign in here and the agent can use those sites too.
                    Tile(CpIcons.Globe, stringResource(R.string.nav_browser), null, 0) {
                        onClose()
                        browserCtx.startActivity(BrowserActivity.intent(browserCtx, null))
                    },
                    Tile(CpIcons.Chart, stringResource(R.string.nav_traces), null, 0) {
                        onClose()
                        onOpenTraces()
                    },
                )
            // User 2026-12-06: the tiles took the space the chats need. They fold behind one header (folded by default);
            // the choice is kept, and a waiting badge still shows on the folded header.
            val uiPrefs = remember { app.getSharedPreferences("settings", Context.MODE_PRIVATE) }
            var appsOpen by remember { mutableStateOf(uiPrefs.getBoolean("drawer_apps_open", false)) }
            val waiting = tiles.sumOf { it.badge }
            val toggleLabel = stringResource(if (appsOpen) R.string.drawer_apps_collapse else R.string.drawer_apps_expand)
            Row(
                Modifier.fillMaxWidth().clip(Radius.md).clickable(role = Role.Button, onClickLabel = toggleLabel) {
                    appsOpen = !appsOpen
                    uiPrefs.edit().putBoolean("drawer_apps_open", appsOpen).apply()
                }.padding(start = Space.sm, top = Space.md, bottom = Space.sm, end = Space.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                Text(
                    stringResource(R.string.drawer_apps_title),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.labelLarge,
                    color = Cp.colors.labelTertiary,
                )
                if (!appsOpen && waiting > 0) {
                    Text(
                        waiting.toString(),
                        Modifier.clip(Radius.sm).background(Cp.colors.accent).padding(horizontal = Space.xs),
                        style = MaterialTheme.typography.labelSmall,
                        color = Cp.colors.onAccent,
                    )
                }
                Icon(
                    CpIcons.ChevronDown,
                    toggleLabel,
                    Modifier.size(18.dp).rotate(if (appsOpen) 180f else 0f),
                    tint = Cp.colors.labelTertiary,
                )
            }
            if (appsOpen) {
                tiles.chunked(4).forEach { row ->
                    Row(Modifier.fillMaxWidth().padding(vertical = Space.xxs)) {
                        row.forEach { t -> DrawerTile(t, Modifier.weight(1f)) }
                        repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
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

            ProjectSection(
                projects,
                projectCounts,
                projectFilter,
                onPick = { slug -> projectFilter = if (projectFilter == slug) null else slug },
                onNew = { newProject = true },
                onRemove = { removeProject = it },
                onChatHere = { slug ->
                    app.chat.newChat()
                    app.chat.setProject(slug)
                    onClose()
                },
            )
        }

        CpSearchField(query, { query = it }, stringResource(R.string.history_search), Modifier.padding(top = Space.md, bottom = Space.sm).onFocusChanged { inSearch = it.hasFocus })

        if (background.isNotEmpty() && !searching) {
            Text(
                stringResource(R.string.history_running),
                Modifier.padding(start = Space.sm, top = Space.sm),
                style = MaterialTheme.typography.labelMedium,
                color = Cp.colors.labelTertiary,
            )
            background.forEach { r ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = Space.touch).clip(Radius.md).clickable {
                        app.chat.focus(r)
                        onClose()
                    }.padding(horizontal = Space.sm),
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

        val systemLabel = stringResource(R.string.history_system_chat)
        val shown =
            remember(entries, query, systemLabel, projectFilter) {
                val inProject = projectFilter?.let { f -> entries.filter { it.project == f } } ?: entries
                if (query.isBlank()) {
                    inProject
                } else {
                    inProject.filter { matchesQuery(it, query, systemLabel) }
                }
            }
        if (loaded && entries.isEmpty()) {
            Text(
                stringResource(R.string.history_empty),
                Modifier.padding(Space.sm),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelTertiary,
            )
        } else if (shown.isEmpty()) {
            Text(
                stringResource(R.string.history_no_match),
                Modifier.padding(Space.sm),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelTertiary,
            )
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
        LazyColumn(Modifier.weight(1f)) {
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
                        row as DrawerRow.Chat
                        val e = row.entry
                        Box(Modifier.padding(start = if (row.inGroup) Space.lg else 0.dp)) {
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 52.dp)
                                    .clip(Radius.md)
                                    .background(if (e.id == current) Cp.colors.bgModule else Color.Transparent)
                                    .combinedClickable(
                                        onClick = {
                                            app.chat.open(e.id)
                                            onClose()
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
                                Text(
                                    if (e.system) stringResource(R.string.history_system_chat) else e.title,
                                    Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (e.system) Cp.colors.labelSecondary else Cp.colors.labelPrimary,
                                )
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
                                        .clickable {
                                            scope.launch {
                                                withContext(Dispatchers.IO) { app.chat.history.unarchive(a.id) }
                                                app.chat.open(a.id)
                                                onClose()
                                            }
                                        }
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

        if (!searching) DrawerFooter({ onNavigate(Destination.AUTOMATION) }, onNotebook, { onNavigate(Destination.SETTINGS) })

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
                    if (projectFilter == p.slug) projectFilter = null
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

internal class Tile(val icon: ImageVector, val label: String, val value: String?, val badge: Int, val onClick: () -> Unit)

/** One area of the app: icon (with a count badge when something waits), name, and its live value under it. */
@Composable
internal fun DrawerTile(
    t: Tile,
    modifier: Modifier,
) {
    Column(
        modifier.clip(Radius.lg).clickable(role = Role.Button, onClickLabel = t.label, onClick = t.onClick)
            .padding(vertical = Space.sm, horizontal = Space.xxs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        Box {
            Box(Modifier.size(44.dp).clip(Radius.md).background(Cp.colors.bgModule), contentAlignment = Alignment.Center) {
                Icon(t.icon, null, Modifier.size(20.dp), tint = Cp.colors.labelPrimary)
            }
            if (t.badge > 0) {
                Text(
                    t.badge.toString(),
                    Modifier.align(Alignment.TopEnd).clip(Radius.sm).background(Cp.colors.accent).padding(horizontal = Space.xs),
                    style = MaterialTheme.typography.labelSmall,
                    color = Cp.colors.onAccent,
                )
            }
        }
        Text(t.label, style = MaterialTheme.typography.labelMedium, color = Cp.colors.labelPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            t.value ?: " ",
            style = MaterialTheme.typography.labelSmall,
            color = Cp.colors.labelTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The personal agent stands above the chats; the number is what waits for an answer there. */
@Composable
internal fun AgentRow(
    waiting: Int,
    open: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(top = Space.sm).clip(Radius.lg)
            .background(if (open) Cp.colors.accentSoft else Cp.colors.bgModule)
            .clickable(role = Role.Button, onClick = onClick).heightIn(min = 60.dp).padding(horizontal = Space.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        AndroidView({ ClaventMascotView(it) }, Modifier.size(44.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.thread_personal_agent), style = MaterialTheme.typography.titleSmall, color = Cp.colors.labelPrimary)
            Text(
                stringResource(R.string.drawer_agent_desc),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (waiting > 0) {
            Text(
                waiting.toString(),
                Modifier.clip(Radius.sm).background(Cp.colors.accent).padding(horizontal = Space.sm, vertical = Space.xxs),
                style = MaterialTheme.typography.labelMedium,
                color = Cp.colors.onAccent,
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

/** What is not a chat stays within reach under the list. */
@Composable
internal fun DrawerFooter(
    jobs: () -> Unit,
    notes: () -> Unit,
    settings: () -> Unit,
) {
    HorizontalDivider(color = Cp.colors.border)
    Row(Modifier.fillMaxWidth()) {
        listOf(
            Triple(CpIcons.Clock, R.string.jobs_background, jobs),
            Triple(CpIcons.Notebook, R.string.page_notes, notes),
            Triple(CpIcons.Sliders, R.string.tab_settings, settings),
        ).forEach { (icon, label, go) ->
            Column(
                Modifier.weight(1f).clip(Radius.md).clickable(role = Role.Button, onClick = go).heightIn(min = 56.dp).padding(vertical = Space.sm),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Space.xs),
            ) {
                Icon(icon, null, Modifier.size(20.dp), tint = Cp.colors.labelSecondary)
                Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = Cp.colors.labelPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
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
