package dev.clavent.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.automation.AgentTask
import dev.clavent.automation.Trigger
import dev.clavent.chat.ChatItem
import dev.clavent.chat.ChatRenderDerivations
import dev.clavent.chat.ChatRenderMemo
import dev.clavent.chat.NoticeAction
import dev.clavent.chat.autoScrollTarget
import dev.clavent.chat.branchActions
import dev.clavent.chat.chatContentType
import dev.clavent.chat.chatScreenState
import dev.clavent.chat.followAfterScrollEvent
import dev.clavent.chat.runningJobs
import dev.clavent.goals.ui.ChatPlans
import dev.clavent.goals.ui.draftsOf
import dev.clavent.health.ui.HealthChatCard
import dev.clavent.mcp.PauseGate
import dev.clavent.memory.DailyDigest
import dev.clavent.support.WeeklyCoffee
import dev.clavent.ui.chat.AppTour
import dev.clavent.ui.chat.CalmLine
import dev.clavent.ui.chat.ChatDrawerContent
import dev.clavent.ui.chat.ChatLayout
import dev.clavent.ui.chat.ChatTasksSheet
import dev.clavent.ui.chat.EmptyChat
import dev.clavent.ui.chat.HomeActions
import dev.clavent.ui.chat.HomeState
import dev.clavent.ui.chat.JobStepsCard
import dev.clavent.ui.chat.JobsStrip
import dev.clavent.ui.chat.LiveMini
import dev.clavent.ui.chat.LivePip
import dev.clavent.ui.chat.LiveRunBar
import dev.clavent.ui.chat.LiveTask
import dev.clavent.ui.chat.MainComposerTools
import dev.clavent.ui.chat.PendingQuestions
import dev.clavent.ui.chat.PlanStrip
import dev.clavent.ui.chat.ReplyMemory
import dev.clavent.ui.chat.SubagentCardsBar
import dev.clavent.ui.chat.TaskRunningStopPill
import dev.clavent.ui.chat.ThreadInserts
import dev.clavent.ui.chat.TourCard
import dev.clavent.ui.chat.WorkTray
import dev.clavent.ui.chat.agentStop
import dev.clavent.ui.chat.attentionCards
import dev.clavent.ui.chat.calmEligible
import dev.clavent.ui.chat.chatStop
import dev.clavent.ui.chat.imeVisible
import dev.clavent.ui.chat.inPlainWords
import dev.clavent.ui.chat.liveScreenShown
import dev.clavent.ui.chat.liveWindowShown
import dev.clavent.ui.chat.personalAgentStop
import dev.clavent.ui.chat.rememberReplyMemories
import dev.clavent.ui.chat.rememberThreadDay
import dev.clavent.ui.chat.threadPlacement
import dev.clavent.ui.chat.todayRow
import dev.clavent.ui.chat.visibleChatItems
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.settings.SettingsPage
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Hairline
import dev.clavent.ui.theme.Motion
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.ThinkingDots
import dev.clavent.ui.theme.page
import dev.clavent.ui.theme.pageGround
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val LocalApprovalEdit = androidx.compose.runtime.compositionLocalOf<(() -> Unit)?> { null }
internal const val BUBBLE_SHARE = 0.82f

@Composable
fun ChatScreen(
    app: ClaventApp,
    onNavigate: (Destination) -> Unit,
    /** /mcp, /mcp-ekle and /skill-yukle open the MCP and skills page (İş 5). */
    onOpenSettings: (SettingsPage) -> Unit = {},
) {
    val transcript by app.chat.items.collectAsState()
    val res = LocalContext.current.resources
    val items =
        remember(transcript, res) {
            visibleChatItems(transcript).map { it.inPlainWords(res::getString) }
        }
    val recalled = rememberReplyMemories(app, items)
    val busy by app.chat.busy.collectAsState()
    val retrying by app.chat.retrying.collectAsState()
    val taskFallbackName = stringResource(R.string.msg_task_name)
    val list = rememberLazyListState()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var showTrace by remember { mutableStateOf(false) }
    var showChatTasks by remember { mutableStateOf(false) }
    val derivations = remember { ChatRenderMemo() }.get(items) { chatDerivations(it) }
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
    val screenState = chatScreenState(openRun.isLegacy)
    val ready = screenState.showComposer
    var day by rememberSaveable(openRun) { mutableStateOf(false) }
    // Read on each recomposition (items change after every turn), so a new chat's id is seen once it exists.
    val openSession = openRun.sessionId
    val goalDoc by app.goals.goals.store.state.collectAsState()
    val plans = draftsOf(goalDoc.goals, openSession)
    val mainThread = ready && app.chat.isPersonal(openRun)
    val attention = if (mainThread) attentionCards(app) else emptyList()
    val activeJob by app.tasks.running.collectAsState()
    val showJob = mainThread && activeJob != null
    // The one home page (ADR-0122) is an ordinary chat nobody has written in yet; its first message makes it a chat.
    val showWelcome = items.isEmpty() && ready && !mainThread
    val visit = rememberResumeCount()
    val visits = remember { app.getSharedPreferences("thread-visits", Context.MODE_PRIVATE) }
    val lastVisit = remember(visit) { visits.getLong("opened", 0L) }
    val snapshot = if (mainThread) rememberThreadDay(app) else null
    val home =
        snapshot?.copy(
            waiting = attention.filter { it.pending || (it.time >= snapshot.midnight && it.time > lastVisit) },
        )
    val placement =
        remember(items, attention, home?.date) {
            threadPlacement(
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
            calmEligible(latest, lastVisit)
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
            follow = followAfterScrollEvent(programmaticScroll, scrolling, more, follow)
        }
    }
    val lastUserKey = remember(derivations) { derivations.lastUserKey }
    LaunchedEffect(lastUserKey) { follow = true }
    LaunchedEffect(groups.size, thinking, nearTop, latest?.id, showJob, tail) {
        val target = scrollTarget(groups.size + (if (tail) 1 else 0) + (if (showJob) 1 else 0), thinking)
        if (nearTop && !follow) app.chat.loadOlder()
        if (follow && target >= 0) list.scrollToItem(target, Int.MAX_VALUE / 2)
    }
    LaunchedEffect(Unit) { app.chat.refreshCatalog() }

    // Back closes the drawer before it leaves the app.
    BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }
    // Back leads home from every chat, from the day page to the universe, and from there out of the app.
    BackHandler(enabled = (day || !showWelcome) && !drawer.isOpen) {
        if (showWelcome) day = false else app.chat.newChat()
    }
    val original = items.filterIsInstance<ChatItem.User>().lastOrNull { !it.queued }
    val change: (() -> Unit)? =
        if (original == null || !ready) {
            null
        } else {
            { appendText = typedText(original.text) }
        }
    ModalNavigationDrawer(drawerState = drawer, drawerContent = {
        ModalDrawerSheet(Modifier.clip(DrawerDefaults.shape).page(), drawerContainerColor = pageGround) {
            ChatDrawerContent(
                app,
                open = drawer.isOpen,
                onNavigate = { d ->
                    scope.launch { drawer.close() }
                    onNavigate(d)
                },
                onClose = { scope.launch { drawer.close() } },
                onOpenTraces = { showTrace = true },
                onNotebook = {
                    scope.launch { drawer.close() }
                    onOpenSettings(SettingsPage.NOTEBOOK)
                },
            )
        }
    }) {
        Column(
            Modifier.fillMaxSize().pointerInput(calm) {
                if (calm) {
                    awaitPointerEventScope {
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Final)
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
            val jobs = remember(items) { runningJobs(items).size }
            val stop: (() -> Unit)? =
                if (mainThread) {
                    personalAgentStop(app, agentStop(busy, jobs, home?.active ?: 0))
                } else if (busy) {
                    chatStop(app)
                } else {
                    null
                }
            val model by app.settings.dshModel.collectAsState()
            CpTopBar(
                when {
                    showWelcome -> stringResource(if (day) R.string.thread_today else R.string.app_name)
                    mainThread -> stringResource(R.string.thread_personal_agent)
                    title.startsWith(DailyDigest.PROMPT_PREFIX) ->
                        stringResource(R.string.history_system_chat)
                    else -> title.ifBlank { stringResource(R.string.chat_new) }
                },
                subtitle =
                    when {
                        showWelcome -> null
                        mainThread -> home?.active?.takeIf { it > 0 }?.let { stringResource(R.string.thread_quiet_count, it) }
                        busy -> stringResource(R.string.chat_task_running)
                        else -> model
                    },
                leading = {
                    if (showWelcome) {
                        CpIconButton(
                            CpIcons.Menu,
                            stringResource(R.string.chat_menu),
                            { scope.launch { drawer.open() } },
                            tint = Cp.colors.labelPrimary,
                        )
                    } else {
                        CpIconButton(CpIcons.ArrowBack, stringResource(R.string.thread_home), { app.chat.newChat() }, tint = Cp.colors.labelPrimary)
                    }
                },
                actions = {
                    // The stop takes the pill's place while something runs: a narrow phone has no room for both.
                    if (stop != null) TaskRunningStopPill(stop) else ChatModePill(app)
                    if (!showWelcome) {
                        CpIconButton(CpIcons.Plus, stringResource(R.string.chat_new), { app.chat.newChat() }, tint = Cp.colors.labelPrimary)
                    }
                    // E2: only a chat with a session can have handed anything off.
                    val chatSession = currentRun.sessionId
                    var barMenu by remember { mutableStateOf(false) }
                    Box {
                        CpIconButton(
                            CpIcons.MoreVertical,
                            stringResource(R.string.chat_more),
                            { barMenu = true },
                            tint = Cp.colors.labelPrimary,
                        )
                        DropdownMenu(expanded = barMenu, onDismissRequest = { barMenu = false }) {
                            if (!showWelcome) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.history_title)) },
                                    onClick = {
                                        barMenu = false
                                        scope.launch { drawer.open() }
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.jobs_background)) },
                                onClick = {
                                    barMenu = false
                                    onNavigate(Destination.AUTOMATION)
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
                            ChatTasksSheet(
                                app,
                                chatSession,
                                onOpenAutomation = { onNavigate(Destination.AUTOMATION) },
                                onDismiss = { showChatTasks = false },
                            )
                        }
                    }
                },
            )
            // B + D (user 2026-11-29): the live background screen is a bar above the composer or a mini window over the chat.
            // User 2026-12-22: the window opens by itself, so the work is seen without a tap; its x leaves the bar.
            var livePip by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(true) }
            val canWatch = liveScreenShown(app)
            // The running job carries the live screen itself; the window and the bar are for when it is scrolled away.
            val liveOn = liveWindowShown(app)
            val runSteps by openRun.steps.collectAsState()
            val liveKey = if (inJob) groups.last().first().key else LIVE_JOB.takeIf { showJob }
            val miniShown by remember(liveKey) {
                androidx.compose.runtime.derivedStateOf { liveKey != null && list.layoutInfo.visibleItemsInfo.any { it.key == liveKey } }
            }
            val watchJob: () -> Unit = {
                if (canWatch) {
                    livePip = true
                } else {
                    onNavigate(Destination.AUTOMATION)
                }
            }
            // The strip, the live preview and the conversation share what the composer leaves: the composer and its
            // cards are measured first, so a short screen with the keyboard open never pushes the field off screen.
            Column(Modifier.weight(1f).fillMaxWidth()) {
                if (!showWelcome) HorizontalDivider(thickness = Hairline, color = Cp.colors.border)

                Box(Modifier.weight(1f).fillMaxWidth()) {
                    val lastAssistantKey = remember(derivations) { derivations.lastAssistantKey }
                    val lastUserKey = remember(derivations) { derivations.lastUserKey }
                    val replySources = remember(derivations) { derivations.replySources }
                    val healthCards = remember(derivations) { dev.clavent.health.ui.healthCards(items) }
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        state = list,
                        contentPadding =
                            PaddingValues(
                                horizontal = Space.page,
                                vertical = if (items.isEmpty()) 0.dp else Space.md,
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
                                    EmptyChat(
                                        app,
                                        HomeState(
                                            userName,
                                            drafting,
                                            draftText,
                                            day,
                                            onDay = { day = it },
                                        ),
                                        onFill = {
                                            editText = it
                                        },
                                        actions =
                                            HomeActions(
                                                onNavigate = onNavigate,
                                                onOpenAutomation = {
                                                    app.automationDraft.offer(
                                                        AgentTask(
                                                            name = briefingName,
                                                            prompt = briefingPrompt,
                                                            trigger =
                                                                Trigger(
                                                                    "daily",
                                                                    time = "08:00",
                                                                ),
                                                        ),
                                                    )
                                                    onNavigate(Destination.AUTOMATION)
                                                },
                                            ),
                                    )
                                }
                            }
                        }
                        items(groups, key = { it.first().key }, contentType = { chatContentType(it) }) { group ->
                            if (home != null && group.first() is ChatItem.User) {
                                ThreadInserts(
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
                                            branchActions(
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
                                        onNavigate(Destination.CHECKLISTS)
                                    },
                                    settled = !(busy && row.key == lastAssistantKey),
                                    sources = replySources[row.key].orEmpty(),
                                    onOpenTrace = { showTrace = true },
                                    onSendText = if (!busy && row.key == lastAssistantKey) ({ t: String -> app.chat.send(t) }) else null,
                                    onSaveTask = { text ->
                                        app.automationDraft.offer(
                                            AgentTask.fromMessage(
                                                text,
                                                taskFallbackName,
                                                app.chat.currentSession(),
                                            ),
                                        )
                                        onNavigate(Destination.AUTOMATION)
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
                                        HealthChatCard(app, card) { metric ->
                                            app.healthDesk.metricOpen.value = metric
                                            onNavigate(Destination.HEALTH)
                                        }
                                    }
                                }
                                recalled[row.key]?.let { memories ->
                                    ReplyMemory(memories) { id ->
                                        app.memoryItemOpen.offer(id)
                                        onNavigate(Destination.MEMORY)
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
                                                        onOpenSettings(SettingsPage.MODELS)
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
                                                        onOpenSettings(SettingsPage.GAPS)
                                                    }
                                                    NoticeAction.OPEN_TOOL -> {
                                                        app.ownTools.open.offer(row.actionArg.orEmpty())
                                                        onOpenSettings(SettingsPage.OWN_TOOLS)
                                                    }
                                                }
                                            },
                                        ) { Text(label) }
                                    }
                                }
                                if (row is ChatItem.User && row.key == lastUserKey) DecisionChip(app, row.text)
                            } else {
                                CompositionLocalProvider(LocalApprovalEdit provides change) {
                                    JobStepsCard(
                                        tools = group.filterIsInstance<ChatItem.Tool>(),
                                        transcript = group,
                                        running = busy && group === groups.lastOrNull(),
                                        approvals = app.approvals,
                                        showApproval = inlineApproval && group === groups.lastOrNull(),
                                        plan = runSteps?.items.orEmpty(),
                                        since = openRun.turnStartedAt,
                                        screen = if (liveOn) ({ LiveMini(app) }) else null,
                                    )
                                }
                            }
                        }
                        if (tail) {
                            item(key = "thread-tail") {
                                ThreadInserts(home, placement, null, onNavigate, watchJob)
                            }
                        }
                        if (plans.isNotEmpty()) {
                            item(key = "goal-plans") {
                                ChatPlans(app, plans) { editText = it }
                            }
                        }
                        if (showJob) {
                            item(key = LIVE_JOB) {
                                LiveTask(app)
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
                            todayRow(placement, groups.map { g -> g.first().key })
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
                            Brush.verticalGradient(
                                listOf(Color.Transparent, pageGround),
                            )
                        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(16.dp).background(fade))
                    }
                    if (calm && latest != null) {
                        Box(Modifier.align(Alignment.TopCenter).padding(horizontal = Space.md)) {
                            CalmLine(latest, home.waiting, onNavigate) { touched = true }
                        }
                    }
                    if (livePip && !miniShown) LivePip(app, onClose = { livePip = false })
                }
            }
            // 2026-12-06: every card above the composer shares one capped, scrolling tray, so the conversation keeps room.
            val trayMax =
                ChatLayout.trayMaxDp(
                    LocalConfiguration.current.screenHeightDp,
                    imeVisible(),
                    asking = pendingApprovals.isNotEmpty(),
                )
            Column(
                Modifier.fillMaxWidth().heightIn(max = trayMax.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                CompositionLocalProvider(LocalApprovalEdit provides change) {
                    PendingApprovals(app.approvals) {
                        onOpenSettings(SettingsPage.APP_ACCESS)
                    }
                }
                PendingQuestions(app.questions)
                PlanStrip(app.chat)
                WorkTray(app, onOpenAutomation = { onNavigate(Destination.AUTOMATION) })
                JobsStrip(app)
                val paused by PauseGate.shared.paused.collectAsState()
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
                if (!livePip && !miniShown) LiveRunBar(app, onPopOut = { livePip = true })
                SubagentCardsBar(app)
            }
            // Tasarım 5 · uygulama turu: four tips on an empty chat, once (Hakkında reopens it).
            val tourDone by app.settings.tourDone.collectAsState()
            if (AppTour.show(tourDone, items.isEmpty())) {
                var tourStep by rememberSaveable { mutableStateOf(0) }
                TourCard(
                    tourStep,
                    onNext = { AppTour.next(tourStep)?.let { tourStep = it } ?: app.settings.setTourDone(true) },
                    onSkip = { app.settings.setTourDone(true) },
                )
            }
            WeeklyCoffee(app, emptyChat = items.isEmpty() && !drafting, tourDone = tourDone)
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
                        MainComposerTools(
                            app,
                            openSecurity = { onOpenSettings(SettingsPage.SECURITY) },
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
                            ACTION_MCP, ACTION_MCP_ADD, ACTION_SKILL -> onOpenSettings(SettingsPage.MCP_SKILLS)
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
        Dialog(
            onDismissRequest = { showTrace = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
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

/** The memoized structural derivations of [items] (perf item 5): grouping, chips, titles, last keys. */
private fun chatDerivations(items: List<ChatItem>): ChatRenderDerivations = dev.clavent.chat.chatDerivations(items, ::groupTools)

/** The auto-scroll landing index for the current group count (perf items 5/6 gate). */
private fun scrollTarget(
    groupCount: Int,
    thinking: Boolean,
): Int = autoScrollTarget(groupCount, thinking)
