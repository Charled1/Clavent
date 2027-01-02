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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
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
import dev.clavent.chat.StreamEvent
import dev.clavent.chat.autoScrollTarget
import dev.clavent.chat.chatContentType
import dev.clavent.chat.chatScreenState
import dev.clavent.chat.followAfterScrollEvent
import dev.clavent.chat.runningJobs
import dev.clavent.goals.ui.ChatPlans
import dev.clavent.goals.ui.draftsOf
import dev.clavent.memory.DailyDigest
import dev.clavent.support.StarAsk
import dev.clavent.support.WeeklyCoffee
import dev.clavent.ui.chat.AppTour
import dev.clavent.ui.chat.CalmLine
import dev.clavent.ui.chat.EmptyChat
import dev.clavent.ui.chat.HomeActions
import dev.clavent.ui.chat.HomeState
import dev.clavent.ui.chat.JobStepsCard
import dev.clavent.ui.chat.LiveMini
import dev.clavent.ui.chat.LivePip
import dev.clavent.ui.chat.LiveTask
import dev.clavent.ui.chat.MainComposerTools
import dev.clavent.ui.chat.StepVoice
import dev.clavent.ui.chat.ThreadInserts
import dev.clavent.ui.chat.TourActs
import dev.clavent.ui.chat.TourInvite
import dev.clavent.ui.chat.TourLight
import dev.clavent.ui.chat.TourSpots
import dev.clavent.ui.chat.WorkCloud
import dev.clavent.ui.chat.WorkShape
import dev.clavent.ui.chat.agentStop
import dev.clavent.ui.chat.attentionCards
import dev.clavent.ui.chat.calmEligible
import dev.clavent.ui.chat.chatStop
import dev.clavent.ui.chat.inPlainWords
import dev.clavent.ui.chat.liveScreenShown
import dev.clavent.ui.chat.liveWindowShown
import dev.clavent.ui.chat.personalAgentStop
import dev.clavent.ui.chat.rememberReplyMemories
import dev.clavent.ui.chat.rememberThreadDay
import dev.clavent.ui.chat.threadPlacement
import dev.clavent.ui.chat.todayRow
import dev.clavent.ui.chat.tourSpot
import dev.clavent.ui.chat.visibleChatItems
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.settings.SettingsPage
import dev.clavent.ui.theme.ClearBars
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Hairline
import dev.clavent.ui.theme.Motion
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.pageGround
import dev.clavent.ui.theme.readable
import kotlinx.coroutines.launch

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
    val pace by app.chat.pace.collectAsState()
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var showTrace by remember { mutableStateOf(false) }
    val derivations = remember { ChatRenderMemo() }.get(items) { chatDerivations(it) }
    val groups = derivations.groups
    // The job under way says in its own words what it is doing; the dots are for a turn that has no step yet.
    val inJob = busy && groups.lastOrNull()?.let { it.size > 1 || it[0] is ChatItem.Tool } == true
    val thinking = busy && items.lastOrNull() !is ChatItem.Assistant && (!inJob || retrying != null)
    val pendingApprovals by app.approvals.pending.collectAsState()
    val inlineApproval = inJob && pendingApprovals.isNotEmpty()

    // A question needs its buttons in sight: the keyboard gives way to it, what was typed stays.
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(pendingApprovals.firstOrNull()?.id) { if (pendingApprovals.isNotEmpty()) keyboard?.hide() }
    // A message picked for "edit and resend" travels to the composer through here.
    var editText by remember { mutableStateOf<String?>(null) }

    /** D.13: the user message being edited into a branch (survives rotation). */
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingSession by rememberSaveable { mutableStateOf<String?>(null) }
    val openRun by app.chat.current.collectAsState()
    // A5: a legacy (removed-engine) session is archived — readable, but the screen has no send box.
    val screenState = chatScreenState(openRun.isLegacy)
    val ready = screenState.showComposer
    var day by rememberSaveable(openRun) { mutableStateOf(true) }
    // Read on each recomposition (items change after every turn), so a new chat's id is seen once it exists.
    val openSession = openRun.sessionId
    val goalDoc by app.goals.goals.store.state.collectAsState()
    val plans = draftsOf(goalDoc.goals, openSession)
    val mainThread = ready && app.chat.isPersonal(openRun)
    val attention = if (mainThread) attentionCards(app) else emptyList()
    val activeJob by app.tasks.running.collectAsState()
    val showJob = mainThread && activeJob != null
    // The one home page (ADR-0122); what is written there is said in the one chat.
    val showWelcome = items.isEmpty() && ready && openRun.home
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
    // The cards under an answer arrive after its last word and load their figures; the end stays in view until they stand.
    val end by androidx.compose.runtime.rememberUpdatedState(scrollTarget(groups.size + (if (tail) 1 else 0) + (if (showJob) 1 else 0), thinking))
    var returns by remember { mutableStateOf(0) }
    val trip =
        dev.clavent.ui.chat.rememberPermissionTrip(app, items) {
            follow = true
            returns++
        }
    LaunchedEffect(busy, lastUserKey, returns) {
        kotlinx.coroutines.withTimeoutOrNull(CARDS_LOAD_MS) {
            snapshotFlow { list.canScrollForward && !list.isScrollInProgress }.collect { more ->
                if (more && follow && end >= 0) list.scrollToItem(end, Int.MAX_VALUE / 2)
            }
        }
    }
    LaunchedEffect(Unit) { app.chat.refreshCatalog() }

    // Back leads home from every chat, from the map to the day page, and from there out of the app.
    BackHandler(enabled = (!day || !showWelcome)) {
        if (showWelcome) day = true else app.chat.goHome()
    }
    val original = items.filterIsInstance<ChatItem.User>().lastOrNull { !it.queued }
    val change: (() -> Unit)? =
        if (original == null || !ready) {
            null
        } else {
            { appendText = typedText(original.text) }
        }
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
        val title = remember(currentRun, items.isEmpty()) { app.chat.titleOf(currentRun) }
        val jobs = remember(items) { runningJobs(items).size }
        val stop: (() -> Unit)? =
            if (mainThread) {
                personalAgentStop(app, agentStop(busy, jobs, home?.active ?: 0))
            } else if (busy) {
                chatStop(app)
            } else {
                null
            }
        CpTopBar(
            when {
                showWelcome -> stringResource(R.string.app_name_short)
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
                    else -> null
                },
            leading = {
                if (showWelcome) {
                    CpIconButton(
                        CpIcons.Sliders,
                        stringResource(R.string.tab_settings),
                        { onNavigate(Destination.SETTINGS) },
                        Modifier.tourSpot(AppTour.Stop.SETTINGS),
                        tint = Cp.colors.labelPrimary,
                    )
                } else {
                    CpIconButton(CpIcons.ArrowBack, stringResource(R.string.thread_home), { app.chat.goHome() }, tint = Cp.colors.labelPrimary)
                }
            },
            actions = {
                if (showWelcome && stop == null) StopAllPill()
                ChatBarActions(
                    app,
                    stop,
                    home = showWelcome,
                    session = currentRun.sessionId,
                    onChats = { onNavigate(Destination.MENU) },
                    onJobs = { onNavigate(Destination.AUTOMATION) },
                    onTrace = { showTrace = true },
                )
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
                val areaCards = remember(derivations) { dev.clavent.ui.chat.turnCards(items) }
                val waits = remember(derivations) { dev.clavent.ui.chat.waitingPermission(items) != null }
                val keyAsk = remember(derivations) { dev.clavent.ui.chat.waitingKey(items) }
                LazyColumn(
                    if (showWelcome) Modifier.fillMaxSize() else Modifier.fillMaxHeight().readable(),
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
                            ChatMessage(
                                app,
                                scope,
                                row,
                                busy = busy,
                                last = row.key == lastAssistantKey,
                                sources = replySources[row.key].orEmpty(),
                                health = healthCards[row.key].orEmpty(),
                                areas = areaCards[row.key],
                                memories = recalled[row.key],
                                onFill = { editText = it },
                                onBranch = { id, text ->
                                    editingId = id
                                    editingSession = openSession
                                    editText = text
                                },
                                onAgain = { retryLastMessage(app, items) },
                                onTrace = { showTrace = true },
                                onNavigate = onNavigate,
                                onOpenSettings = onOpenSettings,
                            )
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
                                    replanning = runSteps?.replanning == true,
                                    revision = runSteps?.revision ?: 0,
                                    since = openRun.turnStartedAt,
                                    screen = if (liveOn) ({ LiveMini(app) }) else null,
                                )
                            }
                        }
                    }
                    if (waits && !busy) {
                        item(key = "permission", contentType = "permission") {
                            dev.clavent.ui.chat.WaitingPermission(app, items, trip) { editText = it }
                        }
                    }
                    if (keyAsk != null && !busy) {
                        item(key = "key-card", contentType = "key-card") {
                            dev.clavent.ui.chat.WaitingKey(app, keyAsk, items)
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
                        item(key = "thinking", contentType = "thinking") { ThinkingRow(retrying, dots = !inJob) }
                    }
                    pace?.takeIf { (busy && it.steps > 1) || it.again > 0 }?.let { p ->
                        item(key = "pace", contentType = "pace") { PaceLine(p.steps, p.again, p.tool, p.times) }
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
        Column(Modifier.readable()) {
            ChatTray(
                app,
                asking = pendingApprovals.isNotEmpty(),
                editing = editTarget != null,
                onChange = change,
                onStopEditing = { editingId = null },
                onPopOut = { livePip = true }.takeIf { !livePip && !miniShown },
                onNavigate = onNavigate,
                onOpenSettings = onOpenSettings,
                draft = draftText,
            )
            val tourDone by app.settings.tourDone.collectAsState()
            val quiet = !busy && items.isNotEmpty()
            if (quiet && !tourDone && !showWelcome) {
                TourInvite(onShow = { app.chat.goHome() }, onNo = { app.settings.setTourDone(true) })
            }
            if (!showWelcome) StarAsk(app, items, busy, tourDone)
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
                            ACTION_HISTORY -> onNavigate(Destination.MENU)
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
    HomeTour(app, home = showWelcome) { day = it }
    if (showTrace) {
        Dialog(
            onDismissRequest = { showTrace = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            ClearBars()
            TraceScreen(app, onClose = { showTrace = false })
        }
    }
    checklistDraft?.let { draft ->
        ChecklistDraftDialog(
            onDismiss = { checklistDraft = null },
            onReplace = { editText = draft },
            onAppend = { appendText = draft },
        )
    }
}

/** How many times the model answered so far, and in the warning color what it does over and over. */
@Composable
internal fun PaceLine(
    steps: Int,
    again: Int,
    tool: String,
    times: Int,
) {
    val count = stringResource(R.string.pace_steps, steps)
    Column(Modifier.padding(top = Space.sm)) {
        Text(count, style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
        if (again > 0) {
            val voice = remember(tool) { StepVoice.of(tool, "") }
            val what = voice.arg?.let { stringResource(voice.did, it) } ?: stringResource(voice.did)
            Text(stringResource(R.string.pace_again, what, times), style = MaterialTheme.typography.bodySmall, color = Cp.colors.warn)
        }
    }
}

/** The model has no step yet: the dots of its thinking, and the engine's retries said aloud instead of silence (UX bulgusu 1). */
@Composable
private fun ThinkingRow(
    retrying: StreamEvent.Retrying?,
    dots: Boolean,
) {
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
        if (dots) {
            Row(Modifier.padding(vertical = Space.sm), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                WorkCloud(WorkShape.THINK)
                Text(stringResource(R.string.chat_thinking), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary)
            }
        }
    }
}

/** A list item sent here while something is already written: put it in its place, or after it. */
@Composable
private fun ChecklistDraftDialog(
    onDismiss: () -> Unit,
    onReplace: () -> Unit,
    onAppend: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.checklist_draft_title)) },
        text = { Text(stringResource(R.string.checklist_draft_desc)) },
        confirmButton = {
            TextButton(onClick = {
                onReplace()
                onDismiss()
            }) { Text(stringResource(R.string.checklist_replace)) }
        },
        dismissButton = {
            TextButton(onClick = {
                onAppend()
                onDismiss()
            }) { Text(stringResource(R.string.checklist_append)) }
        },
    )
}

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

/** How long the end of the chat is held in view for the cards of a finished answer. */
private const val CARDS_LOAD_MS = 3_000L

/** The list key of the scheduled job at work. */
private const val LIVE_JOB = "live-job"

/** What belongs to the steps of a job: the calls, the thoughts between them and the commands they started. */
private fun ChatItem.isWork() = this is ChatItem.Tool || this is ChatItem.Reasoning || this is ChatItem.Job

/** One expandable card per stretch of work. User text, answers and notices always keep their own rows. */
fun groupTools(items: List<ChatItem>): List<List<ChatItem>> =
    buildList {
        var start = 0
        while (start < items.size) {
            var end = start
            var hasTool = false
            while (end < items.size && items[end].isWork()) {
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

/** The tour over the real home (ADR-0124). */
@Composable
private fun HomeTour(
    app: ClaventApp,
    home: Boolean,
    onDay: (Boolean) -> Unit,
) {
    val done by app.settings.tourDone.collectAsState()
    val shown = AppTour.show(done, home)
    var at by rememberSaveable { mutableStateOf(0) }
    val step = at
    val stop = AppTour.stop(step)
    val end = {
        at = 0
        onDay(true)
        app.settings.setTourDone(true)
    }
    val go = {
        when {
            AppTour.next(step) == null -> end()
            else -> at = step + 1
        }
    }
    // The tour speaks of the day page, never of the map behind it.
    LaunchedEffect(shown) { if (shown) onDay(true) }
    DisposableEffect(shown) {
        TourSpots.on = shown
        onDispose {
            TourSpots.on = false
            TourSpots.at.clear()
        }
    }
    if (!shown) return
    TourSpots.onTap = { tapped ->
        when {
            tapped != stop || !stop.real -> Unit
            stop == AppTour.Stop.SETTINGS -> app.settings.setTourDone(true)
            else -> at = step + 1
        }
    }
    TourLight(step, TourSpots.at[stop], TourActs(go, end))
}
