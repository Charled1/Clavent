package dev.clavent.ui

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.speech.SpeechRecognizer
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.chat.Attachments
import dev.clavent.chat.ChatItem
import dev.clavent.chat.NoticeAction
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.TaskCalls
import dev.clavent.policy.WorkMode
import dev.clavent.ui.chat.LivePip
import dev.clavent.ui.chat.displayText
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpChip
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Hairline
import dev.clavent.ui.theme.Motion
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.StateDot
import dev.clavent.ui.theme.ThinkingDots
import dev.clavent.ui.theme.hairline
import dev.clavent.voice.VoiceError
import dev.clavent.voice.VoiceState
import dev.clavent.ui.chat.inPlainWords
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val LocalApprovalEdit = androidx.compose.runtime.compositionLocalOf<(() -> Unit)?> { null }
private const val BUBBLE_SHARE = 0.82f

@Composable
fun ChatScreen(
    app: ClaventApp,
    onNavigate: (dev.clavent.ui.nav.Destination) -> Unit,
    /** /mcp, /mcp-ekle and /skill-yukle open the MCP and skills page (İş 5). */
    onOpenSettings: (dev.clavent.ui.settings.SettingsPage) -> Unit = {},
) {
    val transcript by app.chat.items.collectAsState()
    val res = LocalContext.current.resources
    val items =
        remember(transcript, res) {
            dev.clavent.ui.chat.visibleChatItems(transcript).map { it.inPlainWords(res::getString) }
        }
    val recalled = dev.clavent.ui.chat.rememberReplyMemories(app, items)
    val busy by app.chat.busy.collectAsState()
    val retrying by app.chat.retrying.collectAsState()
    val taskFallbackName = stringResource(R.string.msg_task_name)
    val list = rememberLazyListState()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var showTrace by remember { mutableStateOf(false) }
    var showChatTasks by remember { mutableStateOf(false) }
    val derivations = remember { dev.clavent.chat.ChatRenderMemo() }.get(items) { chatDerivations(it) }
    val groups = derivations.groups
    // The job under way says in its own words what it is doing; the dots are for a turn that has no step yet.
    val inJob = busy && groups.lastOrNull()?.let { it.size > 1 || it[0] is ChatItem.Tool } == true
    val thinking = busy && items.lastOrNull() !is ChatItem.Assistant && (!inJob || retrying != null)
    val pendingApprovals by app.approvals.pending.collectAsState()
    val inlineApproval = inJob && pendingApprovals.isNotEmpty()
    // A message picked for "edit and resend" travels to the composer through here.
    var editText by remember { mutableStateOf<String?>(null) }

    /** D.13: the user message being edited into a branch (survives rotation). */
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingSession by rememberSaveable { mutableStateOf<String?>(null) }
    val openRun by app.chat.current.collectAsState()
    // A5: a legacy (removed-engine) session is archived — readable, but the screen has no send box.
    val screenState = dev.clavent.chat.chatScreenState(openRun.isLegacy)
    val ready = screenState.showComposer
    var mapView by rememberSaveable(openRun) { mutableStateOf(false) }
    val firstRequest = items.firstOrNull() as? ChatItem.User
    val runningMap = mapView && busy && dev.clavent.ui.chat.isAtlasTurn(items)
    // Read on each recomposition (items change after every turn), so a new chat's id is seen once it exists.
    val openSession = openRun.sessionId
    val goalDoc by app.goals.goals.store.state.collectAsState()
    val plans = dev.clavent.goals.ui.draftsOf(goalDoc.goals, openSession)
    val mainThread = dev.clavent.ui.chat.showsBackground(openSession, app.chat.mainSession, ready)
    val attention = if (mainThread && !runningMap) dev.clavent.ui.chat.attentionCards(app) else emptyList()
    val activeJob by app.tasks.running.collectAsState()
    val showJob = mainThread && !runningMap && activeJob != null
    val showEmpty = (items.isEmpty() || runningMap) && ready
    val showWelcome = showEmpty && !showJob && attention.isEmpty() && (!mainThread || runningMap)
    val visit = rememberResumeCount()
    val visits = remember { app.getSharedPreferences("thread-visits", android.content.Context.MODE_PRIVATE) }
    val lastVisit = remember(visit) { visits.getLong("opened", 0L) }
    val snapshot = if (mainThread && !runningMap) dev.clavent.ui.chat.rememberThreadDay(app) else null
    val home =
        snapshot?.copy(
            waiting = attention.filter { it.pending || (it.time >= snapshot.midnight && it.time > lastVisit) },
        )
    val placement =
        remember(items, attention, home?.date) {
            dev.clavent.ui.chat.threadPlacement(
                items.filterIsInstance<ChatItem.User>(),
                attention,
                home?.midnight ?: 0L,
                app.chat::turnTime,
            )
        }
    val tail = home != null && (null in placement.before || (home.hasBrief && placement.briefBefore == null))
    var touched by remember(visit) { mutableStateOf(false) }
    val latest = home?.waiting?.lastOrNull()
    val calm =
        !touched && home != null && !busy && !showJob && pendingApprovals.isEmpty() &&
            !home.quiet && lastVisit >= home.digestTime &&
            dev.clavent.ui.chat.calmEligible(latest, lastVisit)
    LaunchedEffect(visit, mainThread, latest?.id, home?.digest, home?.quiet) {
        if (mainThread && visit > 0 && home?.quiet == false) {
            visits.edit().putLong("opened", System.currentTimeMillis()).apply()
        }
    }
    val editTarget = dev.clavent.chat.editTarget(editingId, editingSession, openSession)
    var appendText by remember { mutableStateOf<String?>(null) }
    var checklistDraft by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { app.chatDraft.take()?.let { checklistDraft = it } }
    val nearTop by remember { androidx.compose.runtime.derivedStateOf { list.firstVisibleItemIndex <= 1 } }
    var follow by remember { mutableStateOf(true) }
    var programmaticScroll by remember { mutableStateOf(false) }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress to list.canScrollForward }.collect { (scrolling, more) ->
            if (scrolling && !programmaticScroll) touched = true
            follow = dev.clavent.chat.followAfterScrollEvent(programmaticScroll, scrolling, more, follow)
        }
    }
    val lastUserKey = remember(derivations) { derivations.lastUserKey }
    LaunchedEffect(lastUserKey) { follow = true }
    LaunchedEffect(groups.size, thinking, nearTop, runningMap, latest?.id, showJob, tail) {
        if (runningMap) return@LaunchedEffect
        val target = scrollTarget(groups.size + (if (tail) 1 else 0) + (if (showJob) 1 else 0), thinking)
        if (nearTop && !follow) app.chat.loadOlder()
        if (follow && target >= 0) list.scrollToItem(target, Int.MAX_VALUE / 2)
    }
    LaunchedEffect(Unit) { app.chat.refreshCatalog() }

    // Back closes the drawer before it leaves the app.
    androidx.activity.compose.BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }
    androidx.activity.compose.BackHandler(enabled = !mainThread && !drawer.isOpen) { app.chat.openMain() }
    val goalsMenu by app.settings.goals.menu.collectAsState()
    val original = items.filterIsInstance<ChatItem.User>().lastOrNull { !it.queued }
    val change: (() -> Unit)? =
        if (original == null || !ready) {
            null
        } else {
            { appendText = typedText(original.text) }
        }
    ModalNavigationDrawer(drawerState = drawer, drawerContent = {
        ModalDrawerSheet(drawerContainerColor = Cp.colors.bgLayer1) {
            dev.clavent.ui.chat.AreasDrawer(drawer.isOpen, { destination ->
                scope.launch { drawer.close() }
                if (destination == dev.clavent.ui.nav.Destination.CHAT) {
                    app.chat.openMain()
                } else {
                    onNavigate(destination)
                }
            }, onHome = {
                scope.launch { drawer.close() }
                app.chat.newChat()
            }, goals = goalsMenu, onNotebook = {
                scope.launch { drawer.close() }
                onOpenSettings(dev.clavent.ui.settings.SettingsPage.NOTEBOOK)
            }) {
                dev.clavent.ui.chat.ChatDrawerContent(
                    app,
                    open = drawer.isOpen,
                    onNavigate = { d ->
                        scope.launch { drawer.close() }
                        onNavigate(d)
                    },
                    onClose = { scope.launch { drawer.close() } },
                    onOpenTraces = { showTrace = true },
                )
            }
        }
    }) {
        Column(
            Modifier.fillMaxSize().pointerInput(calm) {
                if (calm) {
                    awaitPointerEventScope {
                        do {
                            val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Final)
                        } while (event.changes.any { it.pressed })
                    }
                    touched = true
                }
            },
        ) {
            var drafting by remember { mutableStateOf(false) }
            var draftText by remember { mutableStateOf("") }
            val currentRun by app.chat.current.collectAsState()
            // The open chat's name (the user's name for it, else its first question); "Yeni sohbet" only for a new one.
            val title = remember(currentRun, items.isEmpty(), drawer.isOpen) { app.chat.titleOf(currentRun) }
            if (mainThread) {
                val jobs = remember(items) { dev.clavent.chat.runningJobs(items).size }
                val stop = dev.clavent.ui.chat.agentStop(busy, jobs, home?.active ?: 0)
                dev.clavent.ui.chat.ThreadBar(
                    home?.active ?: 0,
                    calm,
                    onNavigate,
                    onHome = { app.chat.newChat() },
                    onStop = dev.clavent.ui.chat.personalAgentStop(app, stop),
                ) {
                    scope.launch { drawer.open() }
                }
            } else {
                CpTopBar(
                    when {
                        showWelcome -> stringResource(R.string.app_name)
                        title.startsWith(dev.clavent.memory.DailyDigest.PROMPT_PREFIX) ->
                            stringResource(R.string.history_system_chat)
                        else -> title.ifBlank { stringResource(R.string.chat_new) }
                    },
                    subtitle =
                        if (showWelcome) null else run {
                            val model by app.settings.dshModel.collectAsState()
                            // Stitch 01: the mode word moved into the pill beside the actions;
                            // the subtitle keeps the app name and the model only.
                            listOf(
                                stringResource(R.string.app_name),
                                model,
                                // Stitch 22: while a task runs the subtitle ends with the running word
                                // (the mode itself lives in the pill beside the actions, Stitch 01).
                                if (busy) stringResource(R.string.chat_task_running) else "",
                            ).filter { it.isNotBlank() }.joinToString(" · ")
                        },
                    leading = {
                        CpIconButton(
                            CpIcons.Menu,
                            stringResource(R.string.chat_menu),
                            { scope.launch { drawer.open() } },
                            tint = Cp.colors.labelPrimary,
                        )
                    },
                    actions = {
                        ChatModePill(app)
                        // E2: only a chat with a session can have handed anything off.
                        val chatSession = currentRun.sessionId
                        // Running chat controls.
                        if (busy) {
                            dev.clavent.ui.chat.TaskRunningHeaderStop(app)
                        }
                        var barMenu by remember { mutableStateOf(false) }
                        Box {
                            CpIconButton(
                                CpIcons.MoreVertical,
                                stringResource(R.string.chat_more),
                                { barMenu = true },
                                tint = Cp.colors.labelPrimary,
                            )
                            DropdownMenu(expanded = barMenu, onDismissRequest = { barMenu = false }) {
                                if (!busy) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.chat_new)) },
                                        onClick = {
                                            barMenu = false
                                            app.chat.newChat()
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.jobs_background)) },
                                    onClick = {
                                        barMenu = false
                                        onNavigate(dev.clavent.ui.nav.Destination.AUTOMATION)
                                    },
                                )
                                if (chatSession != null) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.chat_tasks_open)) },
                                        onClick = {
                                            barMenu = false
                                            showChatTasks = true
                                        },
                                    )
                                }
                                DropdownMenuItem(text = { Text(stringResource(R.string.nav_traces)) }, onClick = {
                                    barMenu = false
                                    showTrace = true
                                })
                            }
                        }
                        if (chatSession != null) {
                            if (showChatTasks) {
                                dev.clavent.ui.chat.ChatTasksSheet(
                                    app,
                                    chatSession,
                                    onOpenAutomation = { onNavigate(dev.clavent.ui.nav.Destination.AUTOMATION) },
                                    onDismiss = { showChatTasks = false },
                                )
                            }
                        }
                    },
                )
            }
            // B + D (user 2026-11-29): the live background screen is a bar above the composer or a mini window over the chat.
            // User 2026-12-22: the window opens by itself, so the work is seen without a tap; its x leaves the bar.
            var livePip by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(true) }
            val canWatch = dev.clavent.ui.chat.liveScreenShown(app)
            // The running job carries the live screen itself; the window and the bar are for when it is scrolled away.
            val liveOn = dev.clavent.ui.chat.liveWindowShown(app)
            val runSteps by openRun.steps.collectAsState()
            val liveKey = if (inJob) groups.last().first().key else LIVE_JOB.takeIf { showJob }
            val miniShown by remember(liveKey) {
                androidx.compose.runtime.derivedStateOf { liveKey != null && list.layoutInfo.visibleItemsInfo.any { it.key == liveKey } }
            }
            val watchJob: () -> Unit = {
                if (canWatch) {
                    livePip = true
                } else {
                    onNavigate(dev.clavent.ui.nav.Destination.AUTOMATION)
                }
            }
            // The strip, the live preview and the conversation share what the composer leaves: the composer and its
            // cards are measured first, so a short screen with the keyboard open never pushes the field off screen.
            Column(Modifier.weight(1f).fillMaxWidth()) {
                if (!mainThread) HorizontalDivider(thickness = Hairline, color = Cp.colors.border)

                Box(Modifier.weight(1f).fillMaxWidth()) {
                    val lastAssistantKey = remember(derivations) { derivations.lastAssistantKey }
                    val lastUserKey = remember(derivations) { derivations.lastUserKey }
                    val replySources = remember(derivations) { derivations.replySources }
                    val healthCards = remember(derivations) { dev.clavent.health.ui.healthCards(items) }
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        state = list,
                        contentPadding =
                            androidx.compose.foundation.layout.PaddingValues(
                                horizontal = Space.page,
                                vertical = if (items.isEmpty() || runningMap) 0.dp else Space.md,
                            ),
                    ) {
                        if (items.isEmpty() && screenState.readOnly) {
                            item(key = "empty", contentType = "empty") {
                                Text(
                                    stringResource(R.string.chat_archive_readonly),
                                    Modifier.fillMaxWidth().padding(horizontal = Space.page, vertical = Space.md),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Cp.colors.labelSecondary,
                                )
                            }
                        }
                        if (showWelcome) {
                            item(key = "empty", contentType = "empty") {
                                Box(Modifier.fillParentMaxHeight()) {
                                    val userName by app.settings.userName.collectAsState()
                                    val briefingName = stringResource(R.string.tpl_briefing)
                                    val briefingPrompt = stringResource(R.string.tpl_briefing_prompt)
                                    dev.clavent.ui.chat.EmptyChat(
                                        app,
                                        dev.clavent.ui.chat.HomeState(
                                            userName,
                                            drafting,
                                            if (runningMap) typedText(firstRequest?.text.orEmpty()) else draftText,
                                            mapView,
                                            onToggleMap = { mapView = !mapView },
                                        ),
                                        onFill = {
                                            editText = it
                                        },
                                        actions =
                                            dev.clavent.ui.chat.HomeActions(
                                                onNavigate = onNavigate,
                                                onOpenAutomation = {
                                                    app.automationDraft.offer(
                                                        dev.clavent.automation.AgentTask(
                                                            name = briefingName,
                                                            prompt = briefingPrompt,
                                                            trigger =
                                                                dev.clavent.automation.Trigger(
                                                                    "daily",
                                                                    time = "08:00",
                                                                ),
                                                        ),
                                                    )
                                                    onNavigate(dev.clavent.ui.nav.Destination.AUTOMATION)
                                                },
                                            ),
                                    )
                                }
                            }
                        }
                        items(groups, key = { it.first().key }, contentType = { dev.clavent.chat.chatContentType(it) }) { group ->
                            if (home != null && group.first() is ChatItem.User) {
                                dev.clavent.ui.chat.ThreadInserts(
                                    home,
                                    placement,
                                    group.first().key,
                                    onNavigate,
                                    watchJob,
                                )
                            }
                            if (group.size == 1 && group[0] !is ChatItem.Tool) {
                                val row = group[0]
                                ChatRow(
                                    group[0],
                                    app = app,
                                    onEdit = { editText = it },
                                    onUnqueue = { key -> app.chat.unqueue(key) { back -> editText = back } },
                                    branch =
                                        (group[0] as? ChatItem.User)?.let { u ->
                                            dev.clavent.chat.branchActions(
                                                u,
                                                app.chat.isLastUser(u),
                                                busy,
                                                app.chat.current.value.isDsh,
                                            )
                                        },
                                    onBranchEdit = { id, text ->
                                        editingId = id
                                        editingSession = openSession
                                        editText = text
                                    },
                                    onBranchRetry = { id, text ->
                                        // The original pictures go again (restored from their saved names), not only the text.
                                        val names = (group[0] as? ChatItem.User)?.attachments.orEmpty()
                                        scope.launch {
                                            val images =
                                                withContext(Dispatchers.IO) {
                                                    runCatching {
                                                        app.attachments.restore(
                                                            names,
                                                        ).mapNotNull { it.image }
                                                    }.getOrDefault(emptyList())
                                                }
                                            app.chat.branch(id, text, images)
                                        }
                                    },
                                    onSaveChecklist = { text ->
                                        app.checklistDraft.offer(text)
                                        onNavigate(dev.clavent.ui.nav.Destination.CHECKLISTS)
                                    },
                                    settled = !(busy && row.key == lastAssistantKey),
                                    sources = replySources[row.key].orEmpty(),
                                    onOpenTrace = { showTrace = true },
                                    onSendText = if (!busy && row.key == lastAssistantKey) ({ t: String -> app.chat.send(t) }) else null,
                                    onSaveTask = { text ->
                                        app.automationDraft.offer(
                                            dev.clavent.automation.AgentTask.fromMessage(
                                                text,
                                                taskFallbackName,
                                                app.chat.currentSession(),
                                            ),
                                        )
                                        onNavigate(dev.clavent.ui.nav.Destination.AUTOMATION)
                                    },
                                    // The finished last reply can be asked again; a reply still being written cannot.
                                    onRetry =
                                        if (!busy && group[0].key == lastAssistantKey) {
                                            (
                                                {
                                                    retryLastMessage(app, items)
                                                    Unit
                                                }
                                            )
                                        } else {
                                            null
                                        },
                                )
                                if (!(busy && row.key == lastAssistantKey)) {
                                    healthCards[row.key]?.forEach { card ->
                                        dev.clavent.health.ui.HealthChatCard(app, card) { metric ->
                                            app.healthOpen.value = metric
                                            onNavigate(dev.clavent.ui.nav.Destination.HEALTH)
                                        }
                                    }
                                }
                                recalled[row.key]?.let { memories ->
                                    dev.clavent.ui.chat.ReplyMemory(memories) { id ->
                                        app.memoryItemOpen.offer(id)
                                        onNavigate(dev.clavent.ui.nav.Destination.MEMORY)
                                    }
                                }
                                // UX bulguları 1/5: the action button under a notice (retry, fix the key, ask again).
                                if (row is ChatItem.Notice) {
                                    row.action?.let { action ->
                                        val label =
                                            stringResource(
                                                when (action) {
                                                    NoticeAction.RETRY_LAST -> R.string.msg_retry
                                                    NoticeAction.OPEN_MODELS -> R.string.settings_model_services
                                                    NoticeAction.CHANGE_MODEL -> R.string.chat_change_model
                                                    NoticeAction.REQUEST_AGAIN -> R.string.approval_expired_again
                                                    NoticeAction.OPEN_SKILL_DRAFT -> R.string.skill_draft_open
                                                    NoticeAction.OPEN_GAP -> R.string.gap_notice_open
                                                    NoticeAction.OPEN_TOOL -> R.string.own_notice_open
                                                },
                                            )
                                        val ctx = LocalContext.current
                                        TextButton(
                                            onClick = {
                                                when (action) {
                                                    NoticeAction.RETRY_LAST ->
                                                        retryLastMessage(app, items)
                                                    NoticeAction.OPEN_MODELS, NoticeAction.CHANGE_MODEL ->
                                                        onOpenSettings(dev.clavent.ui.settings.SettingsPage.MODELS)
                                                    NoticeAction.REQUEST_AGAIN ->
                                                        app.chat.send(
                                                            ctx.getString(
                                                                R.string.approval_expired_retry_prompt,
                                                                row.actionArg.orEmpty(),
                                                            ),
                                                        )
                                                    NoticeAction.OPEN_SKILL_DRAFT ->
                                                        openSkillDraft(app, row.actionArg.orEmpty(), onOpenSettings)
                                                    NoticeAction.OPEN_GAP -> {
                                                        app.gapOpen.offer(row.actionArg.orEmpty())
                                                        onOpenSettings(dev.clavent.ui.settings.SettingsPage.GAPS)
                                                    }
                                                    NoticeAction.OPEN_TOOL -> {
                                                        app.ownTools.open.offer(row.actionArg.orEmpty())
                                                        onOpenSettings(dev.clavent.ui.settings.SettingsPage.OWN_TOOLS)
                                                    }
                                                }
                                            },
                                        ) { Text(label) }
                                    }
                                }
                                if (row is ChatItem.User && row.key == lastUserKey) DecisionChip(app, row.text)
                            } else {
                                CompositionLocalProvider(LocalApprovalEdit provides change) {
                                    dev.clavent.ui.chat.JobStepsCard(
                                        tools = group.filterIsInstance<ChatItem.Tool>(),
                                        transcript = group,
                                        running = busy && group === groups.lastOrNull(),
                                        approvals = app.approvals,
                                        showApproval = inlineApproval && group === groups.lastOrNull(),
                                        plan = runSteps?.items.orEmpty(),
                                        since = openRun.turnStartedAt,
                                        screen = if (liveOn) ({ dev.clavent.ui.chat.LiveMini(app) }) else null,
                                    )
                                }
                            }
                        }
                        if (tail && home != null) {
                            item(key = "thread-tail") {
                                dev.clavent.ui.chat.ThreadInserts(home, placement, null, onNavigate, watchJob)
                            }
                        }
                        if (plans.isNotEmpty()) {
                            item(key = "goal-plans") {
                                dev.clavent.goals.ui.ChatPlans(app, plans) { editText = it }
                            }
                        }
                        if (showJob) {
                            item(key = LIVE_JOB) {
                                dev.clavent.ui.chat.LiveTask(app)
                            }
                        }
                        if (thinking) {
                            item(key = "thinking", contentType = "thinking") {
                                Column {
                                    // UX bulgusu 1: the engine's provider retries are visible instead of silence.
                                    retrying?.let { r ->
                                        Text(
                                            stringResource(R.string.chat_retrying, r.attempt, r.maxAttempts),
                                            Modifier.padding(top = Space.md),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Cp.colors.labelSecondary,
                                        )
                                    }
                                    if (!inJob) {
                                        val label = stringResource(R.string.chat_thinking)
                                        ThinkingDots(Modifier.padding(vertical = Space.md).semantics { contentDescription = label })
                                    }
                                }
                            }
                        }
                    }
                    val jump: (Int, Int) -> Unit = { row, offset ->
                        programmaticScroll = true
                        scope.launch {
                            try {
                                list.animateScrollToItem(row, offset)
                            } finally {
                                programmaticScroll = false
                            }
                        }
                    }
                    val todayAt =
                        home?.takeIf { it.hasBrief }?.let {
                            dev.clavent.ui.chat.todayRow(placement, groups.map { g -> g.first().key })
                        }
                    val awayFromToday by remember(todayAt) {
                        androidx.compose.runtime.derivedStateOf {
                            list.layoutInfo.visibleItemsInfo.none { it.index == todayAt }
                        }
                    }
                    androidx.compose.animation.AnimatedVisibility(
                        visible = !follow && list.canScrollForward,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = Space.sm),
                        enter = fadeIn(Motion.fade(Motion.FAST)) + scaleIn(Motion.snap(), initialScale = 0.8f),
                        exit = fadeOut(Motion.fade(Motion.FAST)),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(Space.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (todayAt != null && awayFromToday) {
                                CpButton(stringResource(R.string.thread_today), { jump(todayAt, 0) }, primary = false)
                            }
                            CpIconButton(
                                CpIcons.ArrowDown,
                                stringResource(R.string.chat_scroll_down),
                                onClick = {
                                    follow = true
                                    jump(list.layoutInfo.totalItemsCount - 1, Int.MAX_VALUE / 2)
                                },
                                tint = Cp.colors.labelPrimary,
                                container = Cp.colors.bgModule,
                            )
                        }
                    }
                    if (mainThread) {
                        val fade =
                            androidx.compose.ui.graphics.Brush.verticalGradient(
                                listOf(Color.Transparent, Cp.colors.bgBase),
                            )
                        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(16.dp).background(fade))
                    }
                    if (calm && latest != null && home != null) {
                        Box(Modifier.align(Alignment.TopCenter).padding(horizontal = Space.md)) {
                            dev.clavent.ui.chat.CalmLine(latest, home.waiting, onNavigate) { touched = true }
                        }
                    }
                    if (livePip && !miniShown) LivePip(app, onClose = { livePip = false })
                }
            }
            // 2026-12-06: every card above the composer shares one capped, scrolling tray, so the conversation keeps room.
            val trayMax =
                dev.clavent.ui.chat.ChatLayout.trayMaxDp(
                    androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp,
                    dev.clavent.ui.chat.imeVisible(),
                    asking = pendingApprovals.isNotEmpty(),
                )
            Column(
                Modifier.fillMaxWidth().heightIn(max = trayMax.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                CompositionLocalProvider(LocalApprovalEdit provides change) {
                    PendingApprovals(app.approvals) {
                        onOpenSettings(dev.clavent.ui.settings.SettingsPage.APP_ACCESS)
                    }
                }
                dev.clavent.ui.chat.PendingQuestions(app.questions)
                dev.clavent.ui.chat.PlanStrip(app.chat)
                dev.clavent.ui.chat.WorkTray(app, onOpenAutomation = { onNavigate(dev.clavent.ui.nav.Destination.AUTOMATION) })
                dev.clavent.ui.chat.JobsStrip(app)
                val paused by dev.clavent.mcp.PauseGate.shared.paused.collectAsState()
                if (paused) {
                    Text(
                        stringResource(R.string.chat_paused_strip),
                        Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = Space.xs),
                        style = MaterialTheme.typography.labelMedium,
                        color = Cp.colors.accentText,
                    )
                }
                if (editTarget != null) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = Space.md),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.chat_editing),
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.labelMedium,
                            color = Cp.colors.labelSecondary,
                        )
                        TextButton(onClick = { editingId = null }) {
                            Text(stringResource(R.string.chat_editing_cancel))
                        }
                    }
                }
                if (!livePip && !miniShown) dev.clavent.ui.chat.LiveRunBar(app, onPopOut = { livePip = true })
                dev.clavent.ui.chat.SubagentCardsBar(app)
            }
            // Tasarım 5 · uygulama turu: four tips on an empty chat, once (Hakkında reopens it).
            val tourDone by app.settings.tourDone.collectAsState()
            if (dev.clavent.ui.chat.AppTour.show(tourDone, items.isEmpty())) {
                var tourStep by rememberSaveable { mutableStateOf(0) }
                dev.clavent.ui.chat.TourCard(
                    tourStep,
                    onNext = { dev.clavent.ui.chat.AppTour.next(tourStep)?.let { tourStep = it } ?: app.settings.setTourDone(true) },
                    onSkip = { app.settings.setTourDone(true) },
                )
            }
            dev.clavent.support.WeeklyCoffee(app, emptyChat = items.isEmpty() && !drafting, tourDone = tourDone)
            if (screenState.showComposer) {
                ChatComposer(
                    app,
                    enabled = true,
                    busy = busy,
                    inject = editText,
                    onInjected = { editText = null },
                    appendInject = appendText,
                    onAppended = { appendText = null },
                    tools = {
                        dev.clavent.ui.chat.MainComposerTools(
                            app,
                            it,
                            openSecurity = { onOpenSettings(dev.clavent.ui.settings.SettingsPage.SECURITY) },
                        )
                    },
                    onDraftChange = {
                        drafting = it
                        if (it) touched = true
                    },
                    onDraftText = { draftText = it },
                    branchFrom = editTarget,
                    onSent = { editingId = null },
                    onAction = { action ->
                        when (action) {
                            ACTION_NEW -> app.chat.newChat()
                            ACTION_HISTORY -> scope.launch { drawer.open() }
                            ACTION_MCP, ACTION_MCP_ADD, ACTION_SKILL -> onOpenSettings(dev.clavent.ui.settings.SettingsPage.MCP_SKILLS)
                        }
                    },
                )
            } else {
                Text(
                    stringResource(R.string.chat_archive_readonly),
                    Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = Space.xs),
                    style = MaterialTheme.typography.labelMedium,
                    color = Cp.colors.labelSecondary,
                )
            }
        }
    }
    if (showTrace) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { showTrace = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            TraceScreen(app, onClose = { showTrace = false })
        }
    }
    checklistDraft?.let { draft ->
        AlertDialog(
            onDismissRequest = { checklistDraft = null },
            title = { Text(stringResource(R.string.checklist_draft_title)) },
            text = { Text(stringResource(R.string.checklist_draft_desc)) },
            confirmButton = {
                TextButton(onClick = {
                    editText = draft
                    checklistDraft = null
                }) { Text(stringResource(R.string.checklist_replace)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    appendText = draft
                    checklistDraft = null
                }) { Text(stringResource(R.string.checklist_append)) }
            },
        )
    }
}

/** UX bulgusu 5: how often the approval card's countdown redraws, and the divisor to show its seconds. */

const val ACTION_NEW = "yeni"
const val ACTION_HISTORY = "gecmis"
const val ACTION_MCP = "mcp"
const val ACTION_MCP_ADD = "mcp-ekle"
const val ACTION_SKILL = "skill-yukle"

/** App-side "/" commands; everything else in the palette is passed to Claude Code as typed. */
val APP_ACTIONS =
    listOf(
        ACTION_NEW to R.string.slash_new,
        ACTION_HISTORY to R.string.slash_history,
        ACTION_MCP to R.string.slash_mcp,
        ACTION_MCP_ADD to R.string.slash_mcp_add,
        ACTION_SKILL to R.string.slash_skill,
    )

internal fun Context.findActivity(): Activity? {
    var current = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

/** Tasarım 5 · ses: the filling ring before a spoken message goes; tap = hold to edit. */
@Composable
private fun VoiceSendRing(
    progress: Float,
    onHold: () -> Unit,
    onCancel: () -> Unit,
    onSendNow: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Row(
            Modifier
                .weight(1f)
                .clip(Radius.md)
                .clickable(role = Role.Button, onClick = onHold)
                .padding(Space.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            androidx.compose.material3.CircularProgressIndicator(
                progress = { progress },
                modifier = Modifier.size(Space.lg),
                strokeWidth = Space.xxs,
            )
            Text(stringResource(R.string.voice_ring_wait), style = MaterialTheme.typography.labelMedium, color = Cp.colors.labelSecondary)
        }
        TextButton(onClick = onCancel) { Text(stringResource(R.string.voice_ring_cancel)) }
        TextButton(onClick = onSendNow) { Text(stringResource(R.string.voice_ring_send)) }
    }
}

private fun voiceErrorText(error: VoiceError): Int =
    when (error) {
        VoiceError.PERMISSION -> R.string.voice_permission
        VoiceError.UNAVAILABLE -> R.string.voice_unavailable
        VoiceError.NETWORK -> R.string.voice_network
        VoiceError.SILENCE -> R.string.voice_heard_nothing
        VoiceError.UNKNOWN -> R.string.voice_unknown
    }

/** Hero for a new chat (Dsh shows a large mark, a headline and starter suggestions). */
@Composable
fun effortLabel(value: String): String =
    thinkWord(value)?.let { stringResource(it.short) } ?: value

/** The list key of the scheduled job at work. */
private const val LIVE_JOB = "live-job"

/** One expandable card per stretch of work. User text, answers and notices always keep their own rows. */
fun groupTools(items: List<ChatItem>): List<List<ChatItem>> =
    buildList {
        var start = 0
        while (start < items.size) {
            var end = start
            var hasTool = false
            while (end < items.size && (items[end] is ChatItem.Tool || items[end] is ChatItem.Reasoning)) {
                if (items[end] is ChatItem.Tool) hasTool = true
                end++
            }
            if (end == start) {
                add(listOf(items[start]))
                start++
            } else {
                if (hasTool) {
                    add(items.subList(start, end).toList())
                } else {
                    for (index in start until end) add(listOf(items[index]))
                }
                start = end
            }
        }
    }

/** Chevron that turns when its row opens; the turn runs in the draw phase. */
@Composable
private fun Disclosure(open: Boolean) {
    val turn by animateFloatAsState(if (open) 90f else 0f, Motion.snap(), label = "disclosure")
    Icon(CpIcons.ChevronRight, null, Modifier.size(16.dp).graphicsLayer { rotationZ = turn }, tint = Cp.colors.labelCaption)
}

@Composable
fun WorkModeChip(app: ClaventApp) {
    val mode by app.settings.workMode.collectAsState()
    var open by remember { mutableStateOf(false) }
    val autonomous = mode == WorkMode.AUTONOMOUS
    Box {
        CpChip(
            stringResource(if (autonomous) R.string.work_mode_autonomous else R.string.work_mode_ask),
            onClick = { open = true },
            icon = CpIcons.Shield,
            active = autonomous,
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            WorkMode.entries.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            stringResource(if (option == WorkMode.AUTONOMOUS) R.string.work_mode_autonomous else R.string.work_mode_ask),
                        )
                    },
                    trailingIcon = { if (option == mode) Icon(CpIcons.Check, null, Modifier.size(18.dp), tint = Cp.colors.accent) },
                    onClick = {
                        app.setWorkMode(option)
                        open = false
                    },
                )
            }
        }
    }
}

@Composable
fun PendingApprovals(
    approvals: ApprovalCenter,
    onAppAccess: AppAccessOpener? = null,
) {
    val pending by approvals.pending.collectAsState()
    SharedApproval(pending.firstOrNull(), approvals, onAppAccess = onAppAccess)
    val notice by approvals.notice.collectAsState()
    val shown = notice
    if (pending.isEmpty() && shown != null) {
        androidx.compose.runtime.key(shown.id) { ScreenChangedCard(shown, approvals) }
    }
    // ADR-0064 §8: an active scoped grant stays visible above the composer with one-tap revoke.
    if (pending.isEmpty()) {
        val actives by approvals.grantsStore.actives.collectAsState()
        actives.firstOrNull()?.let { rec -> grantChip(rec, approvals) }
    }
}

/** Milliseconds in a minute, for a grant's remaining time on the chip and the list. */
private const val GRANT_MINUTE_MS = 60_000L

/** The active-grant chip: app · remaining (or the person, when permanent) · revoke. */
@Composable
private fun grantChip(
    rec: dev.clavent.policy.GrantRecord,
    approvals: ApprovalCenter,
) {
    val left = rec.expiresAt?.let { ((it - System.currentTimeMillis()) / GRANT_MINUTE_MS).coerceAtLeast(0L) }
    val span =
        when {
            rec.expiresAt == null -> stringResource(R.string.grants_never)
            left != null && left < 1 -> stringResource(R.string.grants_remaining_min, 1)
            left != null -> stringResource(R.string.grants_remaining_min, left.toInt())
            else -> stringResource(R.string.grants_never)
        }
    val who = rec.targetLabel ?: rec.pkgLabel ?: rec.pkg
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Space.sm, vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Text(
            "$who · $span",
            Modifier.weight(1f),
            style = MaterialTheme.typography.labelMedium,
            color = Cp.colors.labelSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            stringResource(R.string.grants_revoke),
            Modifier.clip(Radius.sm).clickable(role = Role.Button) { approvals.grantsStore.revoke(rec.id) }
                .padding(horizontal = Space.sm, vertical = Space.xs),
            style = MaterialTheme.typography.labelMedium,
            color = Cp.colors.accentText,
        )
    }
}

/** The screen-changed notice: warn tone, the approval card's frame, gone after 20 s or on ✕. */
@Composable
private fun ScreenChangedCard(
    n: ApprovalCenter.Notice,
    approvals: ApprovalCenter,
) {
    val left = ApprovalCenter.NOTICE_MS - (System.currentTimeMillis() - n.at)
    androidx.compose.runtime.LaunchedEffect(n.id) {
        if (left > 0) kotlinx.coroutines.delay(left)
        approvals.clearNotice(n.id)
    }
    if (!ApprovalCenter.noticeVisible(n, System.currentTimeMillis())) return
    val tone = Cp.colors.warn
    val c = n.change
    val why =
        when (c.why) {
            dev.clavent.tools.screen.ScreenChange.Why.OTHER_APP ->
                (c.appLabel ?: c.pkg)?.let { stringResource(R.string.screen_changed_other_app, it) }
                    ?: stringResource(R.string.screen_changed_other_app_unknown)
            dev.clavent.tools.screen.ScreenChange.Why.GONE -> stringResource(R.string.screen_changed_gone)
            dev.clavent.tools.screen.ScreenChange.Why.DIFFERENT -> stringResource(R.string.screen_changed_different)
        }
    Box(
        Modifier.fillMaxWidth().padding(horizontal = Space.sm, vertical = Space.xs).clip(Radius.lg)
            .background(Cp.colors.bgLayer1).hairline(Radius.lg, tone.copy(alpha = 0.5f)),
    ) {
        Row(Modifier.fillMaxWidth().padding(Space.md), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text(
                    stringResource(if (c.sending) R.string.screen_changed_title_send else R.string.screen_changed_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = tone,
                )
                Text(why, style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary)
                Text(
                    stringResource(R.string.screen_changed_next),
                    style = MaterialTheme.typography.bodySmall,
                    color = Cp.colors.labelTertiary,
                )
            }
            val close = stringResource(R.string.screen_changed_close)
            Box(
                Modifier.size(32.dp).clip(Radius.md).clickable(role = Role.Button) { approvals.clearNotice(n.id) }
                    .semantics { contentDescription = close },
                contentAlignment = Alignment.Center,
            ) { Icon(CpIcons.Close, null, Modifier.size(16.dp), tint = Cp.colors.labelTertiary) }
        }
    }
}

internal fun approvalEffect(k: ApprovalKind): Int? =
    when (k) {
        ApprovalKind.MESSAGE -> R.string.approval_effect_message
        ApprovalKind.LOCK -> R.string.approval_effect_lock
        ApprovalKind.MONEY -> R.string.approval_effect_money
        else -> null
    }

/** ADR-0064 §3: the one scope line on the card, e.g. "WhatsApp · Send · Ayşe (+90 5** *** 42)". */
@Composable
internal fun grantScopeText(sc: TaskCalls.ApprovalScope): String {
    val parts = mutableListOf<String>()
    (sc.pkgLabel ?: sc.pkg).takeIf { it.isNotBlank() }?.let { parts += it }
    val action =
        when (sc.action) {
            "SEND" -> stringResource(R.string.access_send)
            "TAP" -> stringResource(R.string.access_tap)
            "READ" -> stringResource(R.string.access_read)
            else -> null
        }
    action?.let { parts += it }
    val target = listOfNotNull(sc.target?.label, sc.target?.masked?.let { "($it)" }).joinToString(" ")
    if (target.isNotBlank()) parts += target
    return parts.joinToString(" · ")
}

@Composable
fun ChatRow(
    item: ChatItem,
    onRetry: (() -> Unit)? = null,
    onEdit: ((String) -> Unit)? = null,
    onSaveChecklist: ((String) -> Unit)? = null,
    app: ClaventApp? = null,
    /** Opens the task editor with the message as a draft; null hides the menu item. */
    onSaveTask: ((String) -> Unit)? = null,
    /** D.13: what this user message offers for branching; null on other rows. */
    branch: dev.clavent.chat.BranchActions? = null,
    onBranchEdit: ((String, String) -> Unit)? = null,
    onBranchRetry: ((String, String) -> Unit)? = null,
    /** False while this reply is still being written: no folding, no buttons yet. */
    settled: Boolean = true,
    /** Sends a next-step button's text; null hides the buttons. */
    onSendText: ((String) -> Unit)? = null,
    /** Gece tasarımı A: takes back a waiting ("Sırada") message by its key; null leaves it as is. */
    onUnqueue: ((String) -> Unit)? = null,
    /** Tasarım 5 güven: the sources this turn used (only tool-using replies); a tap opens the trace. */
    sources: List<dev.clavent.chat.Source> = emptyList(),
    onOpenTrace: (() -> Unit)? = null,
) {
    when (item) {
        is ChatItem.User ->
            Box(Modifier.fillMaxWidth().padding(top = Space.md, bottom = Space.xs), contentAlignment = Alignment.CenterEnd) {
                // Long press: copy, or put the message back in the composer to change and send again.
                var menu by remember(item.key) { mutableStateOf(false) }
                val ctx = LocalContext.current
                val typed = remember(item.text) { typedText(item.text) }
                // A waiting message is an outline, not a filled bubble, until the engine takes it; a tap takes it back.
                val dash = Cp.colors.labelTertiary
                val waiting = item.queued
                Column(
                    Modifier.widthIn(
                        max = (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp * BUBBLE_SHARE).dp,
                    )
                        .clip(Radius.bubbleUser)
                        .then(if (waiting) Modifier.dashedOutline(dash) else Modifier.background(Cp.colors.bubble))
                        .combinedClickable(
                            onClick = { if (waiting) onUnqueue?.invoke(item.key) },
                            onClickLabel = if (waiting) stringResource(R.string.chat_queued_undo) else null,
                            onLongClick = { menu = true },
                            onLongClickLabel = stringResource(R.string.history_actions),
                        )
                        .padding(horizontal = Space.md, vertical = Space.md),
                ) {
                    val labels = untrustedLabels()
                    val said = remember(item.text, labels) { displayText(item.text, labels) }
                    val files = remember(item) { dev.clavent.ui.chat.messageFiles(item.attachments, item.text) }
                    dev.clavent.ui.chat.UserFiles(files)
                    if (said.isNotBlank()) {
                        Text(
                            said,
                            Modifier.padding(top = if (files.isEmpty()) 0.dp else Space.sm),
                            style = MaterialTheme.typography.bodyLarge,
                            color = Cp.colors.labelPrimary,
                        )
                    }
                    // Tasarım 5 · düzenleme: the branch was opened with this edit; a tap shows what it replaced.
                    item.editedFrom?.let { old ->
                        var showOld by remember(item.key) { mutableStateOf(false) }
                        Text(
                            if (showOld) stringResource(R.string.chat_edited_old, typedText(old)) else stringResource(R.string.chat_edited),
                            Modifier.padding(top = Space.xs).clip(Radius.sm)
                                .clickable(role = androidx.compose.ui.semantics.Role.Button) { showOld = !showOld },
                            style = MaterialTheme.typography.labelSmall,
                            color = Cp.colors.labelSecondary,
                        )
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.msg_copy)) }, onClick = {
                            menu = false
                            copyText(ctx, typed)
                        })
                        // M-5 / audit P0.2: the message opens the task editor as a draft; the user saves it there or not.
                        if (onSaveTask != null) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.msg_save_task)) },
                                onClick = {
                                    menu = false
                                    onSaveTask(typed)
                                },
                            )
                        }
                        val id = item.messageId
                        val busyHint: (@Composable () -> Unit)? =
                            if (branch?.enabled == false) {
                                { Text(stringResource(R.string.chat_branch_busy), style = MaterialTheme.typography.bodySmall) }
                            } else {
                                null
                            }
                        if (branch?.edit == true && id != null && onBranchEdit != null) {
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(stringResource(R.string.msg_edit))
                                        busyHint?.invoke()
                                    }
                                },
                                enabled = branch.enabled,
                                onClick = {
                                    menu = false
                                    onBranchEdit(id, typed)
                                },
                            )
                        } else if (onEdit != null) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.msg_edit)) }, onClick = {
                                menu = false
                                onEdit(typed)
                            })
                        }
                        if (branch?.retry == true && id != null && onBranchRetry != null) {
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(stringResource(R.string.chat_retry))
                                        busyHint?.invoke()
                                    }
                                },
                                enabled = branch.enabled,
                                onClick = {
                                    menu = false
                                    onBranchRetry(id, typed)
                                },
                            )
                        }
                    }
                    if (waiting) {
                        Text(
                            stringResource(R.string.chat_queued),
                            style = MaterialTheme.typography.labelSmall,
                            color = Cp.colors.labelSecondary,
                        )
                    }
                    if (item.fast) {
                        Text(
                            stringResource(R.string.chat_fast),
                            style = MaterialTheme.typography.labelSmall,
                            color = Cp.colors.labelSecondary,
                        )
                    }
                }
            }
        is ChatItem.Assistant -> {
            val ctx = LocalContext.current
            var menu by remember(item.key) { mutableStateOf(false) }
            Column(
                Modifier.fillMaxWidth().padding(vertical = Space.sm).combinedClickable(
                    onClick = {},
                    onLongClick = { menu = true },
                    onLongClickLabel = stringResource(R.string.history_actions),
                ),
            ) {
                // Design plan Faz 2: a long settled reply leads with its result; the rest folds under Details.
                // Item 1: an interim status text renders as a muted working note, never as the reply.
                val split =
                    remember(
                        item.text,
                        settled,
                        item.interim,
                    ) { if (settled && !item.interim) dev.clavent.ui.chat.ResultFirst.split(item.text) else null }
                if (item.interim) {
                    dev.clavent.ui.chat.InterimRow(item.key, item.text)
                } else if (split == null) {
                    SelectionContainer { MarkdownText(item.text) }
                } else {
                    var details by remember(item.key) { mutableStateOf(false) }
                    SelectionContainer {
                        MarkdownText(
                            split.first,
                            Modifier.fillMaxWidth().clip(Radius.lg).background(Cp.colors.accentSoft).padding(Space.md),
                        )
                    }
                    Text(
                        stringResource(if (details) R.string.reply_less else R.string.reply_details),
                        Modifier
                            .padding(top = Space.sm)
                            .clip(Radius.sm)
                            .clickable(role = Role.Button) { details = !details }
                            .padding(vertical = Space.xs),
                        style = MaterialTheme.typography.labelLarge,
                        color = Cp.colors.accent,
                    )
                    AnimatedVisibility(details) { SelectionContainer { MarkdownText(split.second, Modifier.padding(top = Space.sm)) } }
                }
                if (item.image != null || item.filePath != null) {
                    dev.clavent.ui.chat.ToolFilePreview(item.image, item.filePath, item.fileMime)
                }
                if (settled && !item.interim && sources.isNotEmpty()) {
                    val sourceRow = stringResource(R.string.source_row)
                    Row(
                        Modifier.padding(top = Space.sm).clip(Radius.sm)
                            .then(
                                if (onOpenTrace != null) {
                                    Modifier.clickable(
                                        role = androidx.compose.ui.semantics.Role.Button,
                                        onClick = onOpenTrace,
                                    )
                                } else {
                                    Modifier
                                },
                            )
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(Space.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(sourceRow, style = MaterialTheme.typography.labelSmall, color = Cp.colors.labelCaption)
                        sources.forEach { src ->
                            Text(
                                stringResource(src.label),
                                Modifier.clip(
                                    Radius.sm,
                                ).background(Cp.colors.bgModule).padding(horizontal = Space.sm, vertical = Space.xxs),
                                style = MaterialTheme.typography.labelSmall,
                                color = Cp.colors.labelSecondary,
                            )
                        }
                    }
                }
                if (onSendText != null && !item.interim) {
                    val longReply = item.text.length > LONG_REPLY
                    val shorter = stringResource(R.string.chat_next_shorter)
                    val next =
                        remember(
                            item.text,
                            shorter,
                        ) {
                            dev.clavent.ui.chat.NextSteps.from(item.text) +
                                if (longReply) listOf(shorter) else emptyList()
                        }
                    if (next.isNotEmpty()) {
                        val sendNow by androidx.compose.runtime.rememberUpdatedState(onSendText)
                        val chipScope = androidx.compose.runtime.rememberCoroutineScope()
                        val pendingSend =
                            remember(
                                item.key,
                            ) {
                                dev.clavent.ui.chat.PendingSend(
                                    chipScope,
                                    dev.clavent.ui.chat.PendingSend.WAIT_MS,
                                ) { sendNow(it) }
                            }
                        val waiting by pendingSend.pending.collectAsState()
                        Row(
                            Modifier.padding(top = Space.sm).horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(Space.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val w = waiting
                            if (w != null) {
                                Text(
                                    stringResource(R.string.chat_chip_sending, w),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Cp.colors.labelSecondary,
                                )
                                CpChip(stringResource(R.string.chat_chip_undo), onClick = { pendingSend.undo() }, active = false)
                            } else {
                                next.forEach { n -> CpChip(n, onClick = { pendingSend.tap(n) }, active = true) }
                            }
                        }
                    }
                }
                // Actions sit under the finished last reply only, so a long chat is not a wall of buttons.
                if (onRetry != null && !item.interim) MessageActions(item.text, onRetry)
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.msg_copy)) }, onClick = {
                        menu = false
                        val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText(ctx.getString(R.string.app_name), item.text))
                    })
                    if (onSaveChecklist != null) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.msg_save_checklist)) }, onClick = {
                            menu = false
                            onSaveChecklist(item.text)
                        })
                    }
                }
            }
        }
        is ChatItem.Tool -> {
            // Dsh-style disclosure row: dot · tool · summary; tap to see the result.
            var open by remember(item.key) { mutableStateOf(false) }
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(Radius.sm)
                    .clickable { open = !open }
                    .padding(vertical = Space.xs, horizontal = Space.xxs),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    StateDot(
                        when {
                            !item.done -> Cp.colors.info
                            item.isError -> Cp.colors.error
                            else -> Cp.colors.success
                        },
                    )
                    Text(item.name, style = MaterialTheme.typography.labelLarge, color = Cp.colors.labelSecondary)
                    // A failed step says why right in the row; the full output is one tap away.
                    val line =
                        if (item.isError) {
                            item.result?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim() ?: item.summary
                        } else {
                            item.summary
                        }
                    Text(
                        line,
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (item.isError) Cp.colors.error else Cp.colors.labelTertiary,
                        maxLines = 1,
                    )
                    Disclosure(open)
                }
                AnimatedVisibility(
                    open && (item.result != null || item.image != null || item.filePath != null),
                    enter = expandVertically(Motion.move()) + fadeIn(),
                    exit = shrinkVertically(Motion.move()) + fadeOut(),
                ) {
                    Column {
                        dev.clavent.ui.chat.ToolFilePreview(item.image, item.filePath, item.fileMime)
                        Text(
                            remember(item.result) { item.result.orEmpty().take(2500) },
                            Modifier.padding(top = Space.sm).fillMaxWidth().clip(Radius.md).background(Cp.colors.codeBlock)
                                .hairline(Radius.md, Cp.colors.border).padding(Space.md),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = Cp.colors.labelSecondary,
                        )
                    }
                }
            }
        }
        is ChatItem.Reasoning -> dev.clavent.ui.chat.ReasoningRow(item.key, item.text)
        is ChatItem.TaskSummary -> dev.clavent.ui.chat.TaskSummaryRow(item)
        is ChatItem.Job ->
            if (app != null) {
                dev.clavent.ui.chat.LiveJobCard(
                    app.chat,
                    item.info,
                )
            } else {
                dev.clavent.ui.chat.JobCard(item.info)
            }
        is ChatItem.Notice ->
            // Learning suggestions carry their candidate in actionArg; other notices are plain text.
            if (dev.clavent.memory.decodeSuggestionArg(item.actionArg) != null && app != null) {
                dev.clavent.ui.chat.LearnedNoticeRow(item) { save, beside -> app.chat.resolveLearned(item.key, save, beside) }
            } else {
                dev.clavent.ui.chat.PlainNoticeRow(item)
            }
    }
}

/** Copy, share and ask-again for a reply. */
@Composable
private fun MessageActions(
    text: String,
    onRetry: () -> Unit,
) {
    val ctx = LocalContext.current
    Row(Modifier.padding(top = Space.xxs)) {
        CpIconButton(CpIcons.Copy, stringResource(R.string.msg_copy), onClick = {
            copyText(ctx, text)
        }, visibleSize = 32.dp, tint = Cp.colors.labelTertiary, haptic = true)
        CpIconButton(CpIcons.Share, stringResource(R.string.msg_share), onClick = {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            runCatching { ctx.startActivity(Intent.createChooser(send, null)) }
        }, visibleSize = 32.dp, tint = Cp.colors.labelTertiary)
        CpIconButton(
            CpIcons.Refresh,
            stringResource(R.string.msg_retry),
            onClick = onRetry,
            visibleSize = 32.dp,
            tint = Cp.colors.labelTertiary,
        )
    }
}

/** Tells Claude which app the user is looking at, for a turn asked over that app (bubble, quick chat). */
fun screenContextPrefix(app: String) =
    "[Bağlam: kullanıcı şu an $app uygulamasında. Bu turda screen_read/screen_capture onun ekranını okur; " +
        "arka planda bir uygulama açarsan araçlar o uygulamaya geçer.]\n"

/** What the user typed, without the app-context line the bubble and quick chat put in front of it. */
fun typedText(message: String): String = dev.clavent.chat.displayPrompt(message)

/** Puts [text] on the clipboard; Android 13+ shows its own confirmation, older versions get a toast. */
fun copyText(
    ctx: android.content.Context,
    text: String,
) {
    ctx.getSystemService(
        android.content.ClipboardManager::class.java,
    ).setPrimaryClip(android.content.ClipData.newPlainText(ctx.getString(R.string.app_name), text))
    if (android.os.Build.VERSION.SDK_INT < 33) Toast.makeText(ctx, R.string.msg_copied, Toast.LENGTH_SHORT).show()
}

/**
 * Text field with image/file attachments, voice input and send/stop. [context] is prepended once (quick chat over another app).
 * [onSent] runs after a message is handed to Claude.
 */
@Composable
fun ChatComposer(
    app: ClaventApp,
    enabled: Boolean,
    busy: Boolean,
    initialText: String = "",
    context: String? = null,
    initialAttachments: List<Uri> = emptyList(),
    /** Text to put in the field now (edit and resend); [onInjected] tells the caller it was taken. */
    inject: String? = null,
    onInjected: () -> Unit = {},
    /** Text to append to the current draft (checklist “Use next”). */
    appendInject: String? = null,
    onAppended: () -> Unit = {},
    startWithVoice: Boolean = false,
    onAction: ((String) -> Unit)? = null,
    onSent: () -> Unit = {},
    /** Replaces the image/file buttons (main chat: ＋ menu, shield, model picker). Mic and send stay. */
    tools: (@Composable (dev.clavent.ui.chat.ComposerActions) -> Unit)? = null,
    /** Told whether the field holds text (the empty chat hides its suggestions while the user types). */
    onDraftChange: (Boolean) -> Unit = {},
    /** The draft as typed (Tasarım 5 harita lights the app it names). */
    onDraftText: (String) -> Unit = {},
    /** D.13: the message being edited; sending opens a branch from it instead of a turn in this chat. */
    branchFrom: String? = null,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // Saveable: a half-written message survives a tab switch, a rotation and the app being put away.
    var text by rememberSaveable { mutableStateOf(initialText) }
    var partial by remember { mutableStateOf<String?>(null) }

    // Said inside the composer: a toast lay over the microphone the user wants to tap again.
    var voiceNote by remember { mutableStateOf<Int?>(null) }
    var showVoiceRationale by remember { mutableStateOf(false) }
    var showVoiceSettings by remember { mutableStateOf(false) }
    var autoSendVoice by remember { mutableStateOf(false) }
    var voiceDraft by remember { mutableStateOf(false) }
    var voicePanel by remember { mutableStateOf(false) }
    // Tasarım 5 · ses: the 1.5 s ring before a spoken message goes (null = nothing waiting), and hands-free talk.
    var pendingSince by remember { mutableStateOf<Long?>(null) }
    var handsFreeOn by remember { mutableStateOf(false) }
    var listenSince by remember { mutableStateOf(0L) }
    val attached = remember { mutableStateListOf<dev.clavent.chat.Attachment>() }

    // Only the names are saved (inline images would overflow the Bundle): the activity recreated behind the photo or
    // file picker gets its attachments back from the uploads folder (OpenCode audit P0.3).
    var attachedNames by rememberSaveable { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(Unit) {
        if (attached.isEmpty() && attachedNames.isNotEmpty()) {
            attached.addAll(withContext(Dispatchers.IO) { app.attachments.restore(attachedNames) })
        }
        androidx.compose.runtime.snapshotFlow { attached.map { it.name } }.collect { attachedNames = it }
    }

    fun attach(uri: Uri?) {
        uri ?: return
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { app.attachments.import(uri) } }
                .onSuccess { attached += it }
                .onFailure { Toast.makeText(ctx, ctx.getString(R.string.chat_attach_failed, it.message), Toast.LENGTH_LONG).show() }
        }
    }

    fun send(
        voice: Boolean,
        override: String? = null,
    ) {
        val body = (override ?: text).trim()
        if (body.isEmpty() && attached.isEmpty()) return
        // Tasarım 5 · elsiz sohbet: a spoken message starts (or keeps) the hands-free talk.
        if (voice && app.settings.handsFree.value) handsFreeOn = true
        // Tasarım 5: a project chat names its project and shared folder first, every turn.
        val projectLine =
            app.chat.currentProject()?.let(app.projects::get)?.let {
                dev.clavent.chat.ProjectStore.contextLine(it.name, app.projects.folder(it).path)
            } ?: ""
        val prefix = projectLine + (context?.let(::screenContextPrefix) ?: "")
        // Asked over an app (bubble/quick chat): this turn is about the user's own screen.
        if (context != null) app.agentScreen.userScreenTurn = true
        // The app map learns requests the user typed that name an app (only the user's own words, never the prefix).
        app.learnFromPrompt(body)
        // Cleared first: a fork that cannot start gives the text back at once (onFailed below).
        text = ""
        if (branchFrom != null) {
            app.chat.branch(
                branchFrom,
                prefix + body + Attachments.note(attached),
                attached.mapNotNull { it.image },
                onFailed = { text = dev.clavent.chat.restoredDraft(text, body) },
            )
        } else {
            app.chat.send(
                prefix + body + Attachments.note(attached),
                images = attached.mapNotNull { it.image },
                attachments = attached.map { it.name },
                speak = voice,
            )
        }
        attached.clear()
        voiceDraft = false
        onSent()
    }

    // Once per composer: a recreated sheet gets them back from the saved names instead of importing them twice.
    var importedInitial by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(initialAttachments) {
        if (!importedInitial) {
            importedInitial = true
            initialAttachments.forEach(::attach)
        }
    }
    val inputFocus = remember { FocusRequester() }
    LaunchedEffect(inject) {
        if (inject != null) {
            text = inject
            if (enabled && !voicePanel) inputFocus.requestFocus()
            voicePanel = false
            onInjected()
        }
    }
    LaunchedEffect(appendInject) {
        if (appendInject != null) {
            pendingSince = null
            voicePanel = false
            text = listOf(text.trim(), appendInject.trim()).filter(String::isNotBlank).joinToString("\n\n")
            onAppended()
        }
    }
    val drafting = text.isNotBlank()
    LaunchedEffect(drafting) { onDraftChange(drafting) }
    LaunchedEffect(text) { onDraftText(text) }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { attach(it) }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { attach(it) }
    // E1: the system camera writes into cache/camera through the private FileProvider; the copy in uploads is what stays.
    var shotPath by rememberSaveable { mutableStateOf<String?>(null) }
    val takePicture =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
            val shot = shotPath?.let { java.io.File(it) }
            shotPath = null
            if (shot == null) return@rememberLauncherForActivityResult
            if (!ok || shot.length() == 0L) {
                shot.delete()
                return@rememberLauncherForActivityResult
            }
            val uri =
                androidx.core.content.FileProvider.getUriForFile(
                    ctx,
                    dev.clavent.capture.CameraShot.authority(ctx.packageName),
                    shot,
                )
            scope.launch {
                runCatching { withContext(Dispatchers.IO) { app.attachments.import(uri) } }
                    .onSuccess { attached += it }
                    .onFailure { Toast.makeText(ctx, ctx.getString(R.string.chat_attach_failed, it.message), Toast.LENGTH_LONG).show() }
                withContext(Dispatchers.IO) { shot.delete() }
            }
        }
    val launchCamera = {
        val shot = dev.clavent.capture.CameraShot.newFile(ctx.cacheDir)
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, dev.clavent.capture.CameraShot.authority(ctx.packageName), shot)
        shotPath = shot.path
        try {
            takePicture.launch(uri)
        } catch (e: android.content.ActivityNotFoundException) {
            shotPath = null
            shot.delete()
            Toast.makeText(ctx, ctx.getString(R.string.plus_camera_missing), Toast.LENGTH_LONG).show()
        }
    }
    val activity = remember(ctx) { ctx.findActivity() }
    val voiceState by app.voice.state.collectAsState()

    fun startVoiceTurn(
        autoSend: Boolean,
        keepClock: Boolean = false,
    ) {
        partial = null
        voiceNote = null
        autoSendVoice = autoSend
        pendingSince = null
        if (!keepClock) listenSince = System.currentTimeMillis()
        app.voice.startListening(
            onPartial = { partial = it },
            onFinal = { spoken ->
                partial = null
                val heard = dev.clavent.voice.VoiceFlow.heard(spoken)
                if (heard.ended) handsFreeOn = false
                val body = dev.clavent.ui.chat.voiceDraftText(text, heard.text)
                if (body.isNotBlank() && heard.text.isNotBlank()) {
                    text = body
                    voiceDraft = true
                    when {
                        autoSendVoice || heard.ended -> {
                            autoSendVoice = false
                            send(voice = true, override = body)
                            if (heard.ended) handsFreeOn = false
                        }
                        app.settings.sendOnSilence.value -> pendingSince = System.currentTimeMillis()
                    }
                }
            },
            onError = { error ->
                partial = null
                if (handsFreeOn && error == VoiceError.SILENCE &&
                    !dev.clavent.voice.VoiceFlow.silenceEnds(System.currentTimeMillis() - listenSince)
                ) {
                    startVoiceTurn(autoSend = false, keepClock = true)
                } else {
                    val wasHandsFree = handsFreeOn
                    handsFreeOn = false
                    if (!(wasHandsFree && error == VoiceError.SILENCE)) {
                        voiceNote = voiceErrorText(error)
                    }
                }
            },
        )
    }

    // The ring: after 1.5 s untouched, the spoken message goes; any edit or a tap on the ring holds it.
    var ringProgress by remember { mutableStateOf(0f) }
    LaunchedEffect(pendingSince) {
        val since = pendingSince ?: return@LaunchedEffect
        while (true) {
            val p = androidx.compose.runtime.withFrameMillis { dev.clavent.voice.VoiceFlow.ring(System.currentTimeMillis() - since) }
            ringProgress = p
            if (p >= 1f) break
        }
        pendingSince = null
        send(voice = true)
    }
    // Hands-free: when the spoken reply ends, the microphone opens again.
    var lastVoiceState by remember { mutableStateOf(VoiceState.IDLE) }
    LaunchedEffect(voiceState) {
        if (lastVoiceState == VoiceState.SPEAKING && voiceState == VoiceState.IDLE && handsFreeOn && enabled) {
            startVoiceTurn(
                autoSend = false,
            )
        }
        lastVoiceState = voiceState
    }

    val voicePermission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                if (enabled && SpeechRecognizer.isRecognitionAvailable(ctx)) {
                    startVoiceTurn(autoSendVoice)
                } else {
                    voiceNote = R.string.voice_unavailable
                }
            } else {
                val permanentlyDenied =
                    activity != null &&
                        !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO)
                if (permanentlyDenied) {
                    showVoiceSettings = true
                } else {
                    voiceNote = R.string.voice_permission
                }
            }
        }

    fun beginVoiceInput(autoSend: Boolean = false) {
        if (!enabled) return
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
            voiceNote = R.string.voice_unavailable
            return
        }
        val granted = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        when {
            granted -> startVoiceTurn(autoSend)
            activity == null -> voiceNote = R.string.voice_permission
            ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO) -> {
                autoSendVoice = autoSend
                showVoiceRationale = true
            }
            else -> {
                autoSendVoice = autoSend
                voicePermission.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    val micTick = androidx.compose.ui.platform.LocalHapticFeedback.current

    fun listen() {
        micTick.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
        if (voiceState == VoiceState.LISTENING) {
            handsFreeOn = false
            app.voice.finishListening()
        } else {
            beginVoiceInput()
        }
    }

    if (showVoiceRationale) {
        AlertDialog(
            onDismissRequest = { showVoiceRationale = false },
            title = { Text(stringResource(R.string.chat_voice)) },
            text = { Text(stringResource(R.string.voice_rationale)) },
            confirmButton = {
                TextButton({
                    showVoiceRationale = false
                    voicePermission.launch(Manifest.permission.RECORD_AUDIO)
                }) { Text(stringResource(R.string.voice_continue)) }
            },
            dismissButton = { TextButton({ showVoiceRationale = false }) { Text(stringResource(R.string.dialog_cancel)) } },
        )
    }
    if (showVoiceSettings) {
        AlertDialog(
            onDismissRequest = { showVoiceSettings = false },
            title = { Text(stringResource(R.string.chat_voice)) },
            text = { Text(stringResource(R.string.voice_permission)) },
            confirmButton = {
                TextButton({
                    showVoiceSettings = false
                    activity?.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)),
                    )
                }) { Text(stringResource(R.string.voice_settings)) }
            },
            dismissButton = { TextButton({ showVoiceSettings = false }) { Text(stringResource(R.string.dialog_cancel)) } },
        )
    }
    DisposableEffect(app.voice) {
        onDispose {
            app.voice.cancelListening()
            app.voice.stopSpeaking()
        }
    }
    LaunchedEffect(startWithVoice, enabled) { if (startWithVoice && enabled) beginVoiceInput(autoSend = true) }

    Column(Modifier.fillMaxWidth().padding(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        if (attached.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                attached.toList().forEach { a ->
                    Row(
                        Modifier.clip(CircleShape).background(Cp.colors.bgModule)
                            .clickable(onClickLabel = stringResource(R.string.chat_remove_attachment, a.name)) { attached.remove(a) }
                            .padding(horizontal = Space.md, vertical = Space.sm),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Space.sm),
                    ) {
                        Icon(CpIcons.Attach, null, Modifier.size(14.dp), tint = Cp.colors.labelSecondary)
                        Text(
                            a.name,
                            Modifier.widthIn(max = 160.dp),
                            style = MaterialTheme.typography.labelLarge,
                            color = Cp.colors.labelSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Icon(CpIcons.Close, null, Modifier.size(14.dp), tint = Cp.colors.labelTertiary)
                    }
                }
            }
        }
        val commands by app.chat.commands.collectAsState()
        val query = text.takeIf { it.startsWith("/") && ' ' !in it && '\n' !in it }?.drop(1)
        if (query != null) {
            val appActions = if (onAction != null) APP_ACTIONS.filter { it.first.startsWith(query, ignoreCase = true) } else emptyList()
            val passThrough = commands.filter { it.contains(query, ignoreCase = true) }.take(30)
            Column(
                Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState())
                    .background(MaterialTheme.colorScheme.surfaceVariant, Radius.sm).padding(Space.xs),
            ) {
                appActions.forEach { (action, label) ->
                    Text(
                        "/$action — ${stringResource(label)}",
                        Modifier.fillMaxWidth().clickable {
                            text = ""
                            onAction?.invoke(action)
                        }.padding(Space.sm),
                    )
                }
                passThrough.forEach { c ->
                    Text("/$c", Modifier.fillMaxWidth().clickable { text = "/$c " }.padding(Space.sm), fontFamily = FontFamily.Monospace)
                }
                if (appActions.isEmpty() && passThrough.isEmpty()) Text(stringResource(R.string.slash_none), Modifier.padding(Space.sm))
            }
        }
        dev.clavent.ui.chat.TypingPreview(app, text)
        // Dsh-style composer: one rounded hairline card holding the field and its actions.
        Column(
            Modifier.fillMaxWidth().clip(Radius.xl).background(Cp.colors.input)
                .hairline(Radius.xl, Cp.colors.borderStrong),
        ) composer@{
            if (pendingSince != null) {
                VoiceSendRing(ringProgress, onHold = { pendingSince = null }, onCancel = {
                    pendingSince = null
                    handsFreeOn = false
                }, onSendNow = {
                    pendingSince = null
                    send(voice = true)
                })
            }
            if (handsFreeOn) {
                Text(
                    stringResource(R.string.voice_hands_free_on),
                    Modifier.fillMaxWidth().clickable(role = androidx.compose.ui.semantics.Role.Button) {
                        handsFreeOn = false
                        app.voice.cancelListening()
                        app.voice.stopSpeaking()
                    }.padding(horizontal = Space.md, vertical = Space.sm),
                    style = MaterialTheme.typography.labelMedium,
                    color = Cp.colors.accentText,
                )
            }
            partial?.let {
                Text(
                    stringResource(R.string.voice_partial, it),
                    Modifier.padding(horizontal = Space.md, vertical = Space.sm),
                    style = MaterialTheme.typography.bodySmall,
                    color = Cp.colors.accentText,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            voiceNote?.let {
                Text(
                    stringResource(it),
                    Modifier.padding(horizontal = Space.md, vertical = Space.sm),
                    style = MaterialTheme.typography.bodySmall,
                    color = Cp.colors.warn,
                )
            }
            if (voicePanel) {
                dev.clavent.ui.chat.ThreadVoice(
                    state = voiceState,
                    levels = app.voice.level,
                    draft = dev.clavent.ui.chat.voiceDraftText(text, partial),
                    onKeyboard = {
                        pendingSince = null
                        handsFreeOn = false
                        app.voice.cancelListening()
                        app.voice.stopSpeaking()
                        text = dev.clavent.ui.chat.voiceDraftText(text, partial)
                        partial = null
                        voiceDraft = false
                        voicePanel = false
                    },
                    onMic = { listen() },
                    sendOrStop =
                        busy to {
                            pendingSince = null
                            if (busy) app.chat.stop() else send(voice = true)
                        },
                )
                return@composer
            }
            TextField(
                value = text,
                onValueChange = {
                    text = it
                    voiceNote = null
                    pendingSince = null
                },
                enabled = enabled,
                modifier = Modifier.fillMaxWidth().focusRequester(inputFocus),
                placeholder = {
                    Text(
                        stringResource(if (busy) R.string.chat_hint_running else R.string.thread_hint),
                        color = Cp.colors.labelSecondary,
                    )
                },
                maxLines = 6,
                textStyle = MaterialTheme.typography.bodyLarge,
                colors =
                    TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        disabledContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent,
                    ),
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = Space.xxs), verticalAlignment = Alignment.CenterVertically) {
                val launchImage = { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                val launchFile = { pickFile.launch(arrayOf("*/*")) }
                if (tools != null) {
                    // Weighted, so it is measured after Mic/Pause/Stop: the model chip shrinks, Stop never runs off the edge.
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        tools(
                            dev.clavent.ui.chat.ComposerActions(
                                launchImage,
                                launchFile,
                                enabled,
                                takePhoto = launchCamera,
                                attach = { attach(it) },
                                edit = { f -> text = f(text) },
                            ),
                        )
                    }
                    CpIconButton(
                        CpIcons.Mic,
                        stringResource(if (voiceState == VoiceState.LISTENING) R.string.voice_stop else R.string.chat_voice),
                        {
                            voicePanel = true
                            listen()
                        },
                        enabled = enabled,
                        tint = Cp.colors.onBrand,
                        container = Cp.colors.brand,
                    )
                } else {
                    CpIconButton(CpIcons.Image, stringResource(R.string.chat_attach_image), launchImage, enabled = enabled)
                    CpIconButton(CpIcons.Attach, stringResource(R.string.chat_attach_file), launchFile, enabled = enabled)
                    CpIconButton(
                        CpIcons.Mic,
                        stringResource(if (voiceState == VoiceState.LISTENING) R.string.voice_stop else R.string.chat_voice),
                        { listen() },
                        enabled = enabled,
                        tint = if (voiceState == VoiceState.LISTENING) Cp.colors.accentText else Cp.colors.labelSecondary,
                    )
                    Box(Modifier.weight(1f))
                }
                // Send and stop share one spot and swap with a quick scale + fade. A draft typed during a run gets its own
                // "add to the running task" button next to Stop (the engine steers it in at the next step).
                val slot = SendSlot.of(busy, hasDraft = enabled && (text.isNotBlank() || attached.isNotEmpty()))
                AnimatedContent(
                    slot,
                    label = "send-stop",
                    transitionSpec = {
                        (
                            fadeIn(Motion.fade(Motion.FAST)) +
                                scaleIn(Motion.snap(), initialScale = 0.7f)
                        ) togetherWith fadeOut(Motion.fade(Motion.FAST))
                    },
                ) { shown ->
                    if (shown != SendSlot.SEND) {
                        val steering = shown == SendSlot.STEER
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // D.14: hold Clavent's next phone action; Resume continues the same call.
                            val paused by dev.clavent.mcp.PauseGate.shared.paused.collectAsState()
                            CpIconButton(
                                if (paused) CpIcons.Play else CpIcons.Pause,
                                stringResource(if (paused) R.string.resume_action else R.string.pause_action),
                                {
                                    if (paused) {
                                        dev.clavent.mcp.PauseGate.shared.resume()
                                    } else {
                                        dev.clavent.mcp.PauseGate.shared.pause()
                                    }
                                },
                                tint = Cp.colors.labelSecondary,
                                haptic = true,
                            )
                            if (steering) {
                                // Gece tasarımı A: Send gives the draft to the running task at its next step; a long
                                // press stops the task first and sends the draft as a new one.
                                SteerButton(
                                    onSend = { send(voice = voiceDraft) },
                                    onStopAndSend = {
                                        if (paused) app.stopEverything() else app.chat.stop()
                                        send(voice = voiceDraft)
                                    },
                                )
                            } else {
                                // Stitch 22: stop moved to the header pill; the composer keeps its
                                // send circle while the task runs (a draft turns it into the steer send). Nothing to send
                                // yet, so it looks like it: a bright circle that does nothing read as broken.
                                Box(
                                    Modifier.size(48.dp).clip(CircleShape).background(Cp.colors.bgModule)
                                        .clickable(
                                            enabled = false,
                                            role = Role.Button,
                                            onClickLabel = stringResource(R.string.chat_send),
                                        ) {},
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        CpIcons.ArrowUp,
                                        stringResource(R.string.chat_send),
                                        Modifier.size(26.dp),
                                        tint = Cp.colors.labelTertiary,
                                    )
                                }
                            }
                        }
                    } else {
                        val canSend = enabled && (text.isNotBlank() || attached.isNotEmpty())
                        CpIconButton(
                            CpIcons.ArrowUp,
                            stringResource(R.string.chat_send),
                            { send(voice = voiceDraft) },
                            enabled = canSend,
                            tint = Cp.colors.onBrand,
                            container = if (canSend) Cp.colors.brand else Cp.colors.bgModule,
                            haptic = true,
                        )
                    }
                }
            }
        }
    }
}

/** Gece tasarımı A: the main button while a task runs and a draft is typed. Tap sends now; long press stops, then sends. */
@Composable
private fun SteerButton(
    onSend: () -> Unit,
    onStopAndSend: () -> Unit,
) {
    val feedback = androidx.compose.ui.platform.LocalHapticFeedback.current
    val stopAndSend = stringResource(R.string.chat_stop_and_send)
    Box(
        Modifier.size(48.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Cp.colors.brand)
            .combinedClickable(
                onClick = {
                    feedback.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                    onSend()
                },
                onClickLabel = stringResource(R.string.chat_steer),
                onLongClick = {
                    feedback.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                    onStopAndSend()
                },
                onLongClickLabel = stopAndSend,
                role = androidx.compose.ui.semantics.Role.Button,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(CpIcons.ArrowUp, stringResource(R.string.chat_steer), Modifier.size(26.dp), tint = Cp.colors.onBrand)
    }
}

/** A dashed rounded outline for a message that is still waiting. */
private fun Modifier.dashedOutline(color: androidx.compose.ui.graphics.Color): Modifier =
    drawBehind {
        val r = 20.dp.toPx()
        drawRoundRect(
            color = color,
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r),
            style =
                androidx.compose.ui.graphics.drawscope.Stroke(
                    width = 1.5.dp.toPx(),
                    pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx())),
                ),
        )
    }

/** Short names for untrusted blocks in a user bubble (see [displayText]). */
@Composable
private fun untrustedLabels(): (String) -> String {
    val notif = stringResource(R.string.untrusted_label_notifications)
    val screen = stringResource(R.string.untrusted_label_screen_memory)
    val sugg = stringResource(R.string.untrusted_label_suggestion)
    val other = stringResource(R.string.untrusted_label_other)
    return remember(notif, screen, sugg, other) {
        { source ->
            when (source) {
                "notifications" -> notif
                "screen-memory" -> screen
                "assistant-suggestion" -> sugg
                else -> other
            }
        }
    }
}

private const val LONG_REPLY = 600

/** Design plan Faz 2: under the last message, what the decision model made of it and how long it took. */
@Composable
private fun DecisionChip(
    app: ClaventApp,
    message: String,
) {
    dev.clavent.ui.chat.OpenInterruptedTurn(app)
    val note by app.decisions.lastTurn.collectAsState()
    val n = note?.takeIf { it.message == message } ?: return
    val text =
        when {
            n.route != null -> stringResource(R.string.chip_job_route, n.route, n.ms.toInt())
            n.chatOnly -> stringResource(R.string.chip_chat, n.ms.toInt())
            n.pAction == null -> return
            n.pAction >= 0.5 -> stringResource(R.string.chip_job, n.ms.toInt())
            else -> stringResource(R.string.chip_unsure, n.ms.toInt())
        }
    Text(
        text,
        Modifier.fillMaxWidth().padding(bottom = Space.xs),
        style = MaterialTheme.typography.labelSmall,
        color = Cp.colors.accent,
        textAlign = androidx.compose.ui.text.style.TextAlign.End,
    )
}

/** RETRY_LAST: re-sends the chat's last user message, when there is one. */
private fun retryLastMessage(
    app: ClaventApp,
    items: List<ChatItem>,
) {
    val last = dev.clavent.chat.lastUserText(items) ?: return
    val request = dev.clavent.chat.retryPrompt(last)
    if (request.isNotBlank()) app.chat.send(request)
}

/** OPEN_SKILL_DRAFT: hands the draft to the MCP and skills page and opens that page. */
private fun openSkillDraft(
    app: ClaventApp,
    name: String,
    onOpenSettings: (dev.clavent.ui.settings.SettingsPage) -> Unit,
) {
    app.skillDraftOpen.offer(name)
    onOpenSettings(dev.clavent.ui.settings.SettingsPage.MCP_SKILLS)
}

/** The memoized structural derivations of [items] (perf item 5): grouping, chips, titles, last keys. */
private fun chatDerivations(items: List<ChatItem>): dev.clavent.chat.ChatRenderDerivations =
    dev.clavent.chat.chatDerivations(items, ::groupTools)

/** The auto-scroll landing index for the current group count (perf items 5/6 gate). */
private fun scrollTarget(
    groupCount: Int,
    thinking: Boolean,
): Int = dev.clavent.chat.autoScrollTarget(groupCount, thinking)

/**
 * The top bar's mode pill (Stitch 01): a dot plus the mode label ("Sor modu" in ask mode), opening
 * the same ask/autonomous menu as the settings chip. The menu also controls full approval.
 */
@Composable
private fun ChatModePill(app: ClaventApp) {
    val mode by app.settings.workMode.collectAsState()
    val full by app.approvals.fullActive.collectAsState()
    var open by remember { mutableStateOf(false) }
    val autonomous = mode == WorkMode.AUTONOMOUS
    Box {
        ApprovalChatModePill(
            label =
                stringResource(
                    when {
                        autonomous && full -> R.string.full_approval_label
                        autonomous -> R.string.work_mode_autonomous
                        else -> R.string.today_mode_ask
                    },
                ),
        ) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            WorkMode.entries.forEach { option ->
                val optionLabel =
                    stringResource(
                        if (option == WorkMode.AUTONOMOUS) {
                            R.string.work_mode_autonomous
                        } else {
                            R.string.work_mode_ask
                        },
                    )
                DropdownMenuItem(
                    text = { Text(optionLabel) },
                    trailingIcon = {
                        if (option == mode) {
                            Icon(CpIcons.Check, null, Modifier.size(18.dp), tint = Cp.colors.accent)
                        }
                    },
                    onClick = {
                        app.setWorkMode(option)
                        open = false
                    },
                )
            }
            if (autonomous) {
                FullApprovalMenuItem(app) { open = false }
            }
        }
    }
}

/** The full-approval toggle inside the mode menu; available only in Autonomous. Hardline still applies. */
@Composable
private fun FullApprovalMenuItem(
    app: ClaventApp,
    onClose: () -> Unit,
) {
    val full by app.approvals.fullActive.collectAsState()
    DropdownMenuItem(
        text = { Text(stringResource(R.string.full_approval_label)) },
        trailingIcon = {
            if (full) Icon(CpIcons.Check, null, Modifier.size(18.dp), tint = Cp.colors.accent)
        },
        onClick = {
            app.approvals.setFull(!full)
            onClose()
        },
    )
    Text(
        stringResource(if (full) R.string.security_mode_full_desc else R.string.work_mode_autonomous_desc),
        Modifier.padding(horizontal = Space.lg, vertical = Space.sm),
        style = MaterialTheme.typography.bodySmall,
        color = Cp.colors.labelSecondary,
    )
}
