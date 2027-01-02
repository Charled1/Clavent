package dev.clavent.chat

import android.content.Context
import dev.clavent.R
import dev.clavent.decision.DecisionHub
import dev.clavent.diag.DiagLog
import dev.clavent.engine.DshEngine
import dev.clavent.engine.DshRoute
import dev.clavent.engine.TurnOutcome
import dev.clavent.mcp.ChatTurns
import dev.clavent.memory.MemoryAuto
import dev.clavent.memory.MemoryCandidate
import dev.clavent.memory.encodeSuggestionArg
import dev.clavent.navpaths.NavPaths
import dev.clavent.policy.ApprovalCenter
import dev.clavent.settings.AppSettings
import dev.clavent.trace.TraceRecorder
import dev.clavent.voice.VoiceController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * Chats on the embedded dsh engine: each chat is a [ChatRun] with its own session on that engine.
 * Starting or opening another chat leaves a busy one running in the background (e.g. a conversation loop), so a new
 * chat never cancels an old chat's task. Permission questions go to phone-mcp's `approve` tool (ADR-0010).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatSession(
    internal val context: Context,
    internal val speakEnabled: () -> Boolean = { true },
    /** Called once when a turn ends, with what it used (M-8): wired to the usage meter at app startup. */
    internal val onTurnEnd: (engine: String, model: String, costUsd: Double?, tokens: Long) -> Unit = { _, _, _, _ -> },
    /** The embedded dsh engine (EngineConnection); null where it is not wired. */
    internal val dshEngine: DshEngine? = null,
    /** Selected model route for new dsh chats/tasks. */
    internal val dshRoute: () -> DshRoute = { DshRoute.DEFAULT },
    /** How each dsh turn on the selected route ended: Settings shows "ready" only after a success. */
    internal val onTurnOutcome: (TurnOutcome?) -> Unit = {},
    /** Why a new dsh turn must not start (a string resource: no key, signed out), or null. */
    internal val credentialCheck: suspend (DshRoute) -> Int? = { null },
    /** A dsh chat's own model route (D.13); null = the Settings default ([dshRoute]). */
    internal val sessionRoute: (String) -> DshRoute? = { null },
    internal val rememberSessionRoute: (String, DshRoute?) -> Unit = { _, _ -> },
    /** A saved route can still run (its provider is set up); otherwise the chat falls back to the default. */
    internal val routeUsable: (DshRoute) -> Boolean = { true },
    /** Which chat turn owns phone calls and approval cards (audit C.11): a new turn and Stop move it on. */
    internal val chatTurns: ChatTurns = ChatTurns.shared,
    internal val trace: TraceRecorder? = null,
    private val voice: VoiceController? = null,
    /** The decision model (ADR-0037): the turn's request for the screen tools, and chat-only turns (D4). */
    internal val decisions: DecisionHub? = null,
    /** Saved routes (İş 4b): each dsh turn is recorded; a chosen route is replayed before the message goes out. */
    internal val navPaths: NavPaths? = null,
) {
    // A reader that dies when a process is closed must never take the app down with it.
    internal val scope =
        CoroutineScope(
            SupervisorJob() + Dispatchers.IO +
                CoroutineExceptionHandler {
                        _,
                        e,
                    ->
                    DiagLog.error(TAG, "chat coroutine", e)
                },
        )
    internal val prefs = context.getSharedPreferences("chat", Context.MODE_PRIVATE)

    /** Tasarım 5 · düzenleme: branch session id → the edit that opened it (new text, old text). */
    private val edits = context.getSharedPreferences("chat_edits", Context.MODE_PRIVATE)

    internal fun editOf(sessionId: String?): EditMarks.Edit? = sessionId?.let { edits.getString(it, null) }?.let(EditMarks::decode)

    private val keys = AtomicLong()

    /** The app's own log of dsh chats (the engine's store cannot be listed): drawer entries and transcripts. */
    internal val dshHistory = DshHistory(File(context.filesDir, "dsh-log"))

    /** Item 28: each running dsh turn leaves a record on disk; a leftover means the process died mid-turn. */
    internal val turnInFlight = TurnInFlightStore(File(context.filesDir, "turn-in-flight"))

    /** App-side skill catalog (the dsh skill roots). */
    private val skillCatalog = SkillCatalog(context.filesDir)

    val history =
        ChatHistory(
            File(context.filesDir, "chat_meta.properties"),
            dshHistory,
            // A5 (ADR-0066): the old proot rootfs home, read-only — legacy transcripts stay readable
            // through ChatHistory, but no engine ever starts from them.
            legacyHome = File(File(context.filesDir, "rootfs"), "root"),
            opencode =
                OpenCodeHistory(
                    File(
                        File(context.filesDir, "rootfs/root/.local/share/opencode"),
                        "opencode.db",
                    ),
                ),
        ).also { scope.launch { runCatching { it.listing() } } }

    /**
     * The legacy chat model/effort prefs, still read by the task runner's older path until that slice
     * removes it; chats themselves run on their dsh route.
     */
    private val _model = MutableStateFlow(prefs.getString("model", "") ?: "")
    val model: StateFlow<String> = _model
    private val _effort = MutableStateFlow(prefs.getString("effort", DEFAULT_EFFORT) ?: DEFAULT_EFFORT)
    val effort: StateFlow<String> = _effort

    /** Final text of each finished turn in any chat (notifications while the app is in the background). */
    internal val repliesOut = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val replies: SharedFlow<String> = repliesOut

    internal val runList = MutableStateFlow<List<ChatRun>>(emptyList())

    /** Every chat with a live or recently used run (the current one included). */
    val runs: StateFlow<List<ChatRun>> = runList

    internal val currentRun =
        MutableStateFlow(
            ChatRun(this, prefs.getString("session", null)).also { r ->
                runList.value = listOf(r)
            },
        )
    val current: StateFlow<ChatRun> = currentRun

    /** The one chat everything is said in. Only a chat begun as it becomes it; an ordinary chat never does. */
    var mainSession: String? = prefs.getString("main-thread", null)
        internal set

    /** Nothing is open but the home page. */
    fun isHome(run: ChatRun): Boolean = run.home && run.items.value.isEmpty()

    fun isPersonal(run: ChatRun): Boolean = run.personal || (run.sessionId != null && run.sessionId == mainSession)

    private var lastExpiredSeen = -1
    private var lastStaleSeen = -1

    /**
     * Approval expiry/stale notices land in the open chat (UX bulguları 4/5). Set once by the app after
     * construction (like [turnPrefix]); setting it starts the collectors.
     */
    var approvals: ApprovalCenter? = null
        set(value) {
            field = value
            if (value != null) bindApprovalNotices(value)
        }

    // UX bulguları 5/4: an approval that timed out — or a tap on a notification whose approval died with the
    // process — used to vanish silently. Both now leave a notice (with an action) in the open chat.
    private fun bindApprovalNotices(ap: ApprovalCenter) {
        scope.launch {
            ap.expired.collect { ex ->
                if (ex != null && ex.id != lastExpiredSeen) {
                    lastExpiredSeen = ex.id
                    currentRun.value.notice(
                        context.getString(R.string.approval_expired_notice),
                        isError = true,
                        action = NoticeAction.REQUEST_AGAIN,
                        actionArg = ex.title,
                    )
                }
            }
        }
        scope.launch {
            ap.stale.collect { st ->
                if (st != null && st.id != lastStaleSeen) {
                    lastStaleSeen = st.id
                    currentRun.value.notice(context.getString(R.string.approval_stale), isError = true)
                }
            }
        }
    }

    val items: StateFlow<List<ChatItem>> = currentRun.flatMapLatest { it.items }.stateIn(scope, SharingStarted.Eagerly, emptyList())
    val busy: StateFlow<Boolean> = currentRun.flatMapLatest { it.busy }.stateIn(scope, SharingStarted.Eagerly, false)

    /** E13: the current chat is in plan mode. */
    val planMode: StateFlow<Boolean> = currentRun.flatMapLatest { it.planMode }.stateIn(scope, SharingStarted.Eagerly, false)

    /** UX bulgusu 1: the engine is retrying its provider call (shown as "retrying (n/max)" while a turn runs). */
    val retrying: StateFlow<StreamEvent.Retrying?> =
        currentRun.flatMapLatest { it.retrying }.stateIn(scope, SharingStarted.Eagerly, null)

    /** Gece tasarımı C: the open chat's subagent cards while its turn runs. */
    val subagents: StateFlow<List<SubagentCard>> =
        currentRun.flatMapLatest { it.subagents }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Stitch 33: every subagent row of the open chat's turn (all depths), for the agent tree. */
    val subagentRows: StateFlow<List<SubagentRow>> =
        currentRun.flatMapLatest { it.subagentRows }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Stitch 33: the subagents the user stopped in the open chat's turn. */
    val stoppedSubagentIds: StateFlow<Set<String>> =
        currentRun.flatMapLatest { it.stoppedSubagentIds }.stateIn(scope, SharingStarted.Eagerly, emptySet())

    /** Gece tasarımı C: the user stops one subagent of the open chat; the main task goes on with its partial work. */
    fun stopSubagent(id: String) = currentRun.value.stopSubagent(id)

    /** Some chat (current or background) is working: drives the bubble. */
    val anyBusy: StateFlow<Boolean> =
        runList.flatMapLatest { list ->
            if (list.isEmpty()) flowOf(false) else combine(list.map { it.busy }) { b -> b.any { it } }
        }.stateIn(scope, SharingStarted.Eagerly, false)

    /** What the working chats are at, step by step, for the bubble. */
    val work: StateFlow<ChatWork> =
        runList.flatMapLatest { list ->
            if (list.isEmpty()) flowOf(ChatWork()) else combine(list.map { r -> combine(r.busy, r.work) { b, w -> b to w } }) { chatWork(it.toList()) }
        }.stateIn(scope, SharingStarted.Eagerly, ChatWork())

    /** How each turn of any chat ended. */
    internal val endsOut = MutableSharedFlow<TurnEnd>(extraBufferCapacity = 8)
    val ends: SharedFlow<TurnEnd> = endsOut

    /** How far the turn is and what it repeats, as the chat on screen has it. */
    val pace: StateFlow<StreamEvent.Pace?> =
        currentRun.flatMapLatest { it.pace }.stateIn(scope, SharingStarted.Eagerly, null)

    /** The todo list progress of a working chat (current or background), for the bubble. */
    val steps: StateFlow<StreamEvent.Steps?> =
        runList.flatMapLatest { list ->
            if (list.isEmpty()) {
                flowOf(null)
            } else {
                combine(list.map { r -> combine(r.busy, r.steps) { b, s -> b to s } }) { activeSteps(it.toList()) }
            }
        }.stateIn(scope, SharingStarted.Eagerly, null)

    /** ADR-0053 (device check 2.8): a line put in front of every message, e.g. the locked-session note; empty by default. */
    var turnPrefix: () -> String = { "" }

    /** A live talk is open (ADR-0105): its turns think briefly, whatever the chat is set to. */
    @Volatile var quick = false

    /** [route] with its short thinking, as the model knows it. */
    internal var bridgeSample: suspend (String, String) -> String? = { _, _ -> null }
    internal var advise: suspend (String, DshRoute, Boolean, Boolean) -> dev.clavent.engine.ModelChoice? = { _, _, _, _ -> null }
    var quickRoute: (DshRoute) -> DshRoute = { it }

    fun send(
        text: String,
        images: List<Pair<String, String>> = emptyList(),
        attachments: List<String> = emptyList(),
        speak: Boolean = false,
    ) {
        // One chat (user 2026-12-31): what is asked from the home page is said there, not in a new chat each time.
        leaveHome()
        // E13: the first send after the user turned plan mode on enters it with the engine's /plan command.
        val armed = _planArmed.value && !planMode.value
        // An engine command ("/compact") must stay first; the prefix goes in front of plain messages only.
        val remoteRecall = memoryAuto?.hasRemoteRecall() == true && !text.trimStart().startsWith("/")
        if (remoteRecall) {
            chatRecall.sendWithRemoteRecall(text, images, attachments, speak, armed)
        } else {
            chatRecall.deliver(text, armed, images, attachments, speak)
        }
        // Both helpers below apply the same plan wrapping and prefix rules as this send did before.
    }

    /** What the last question was waiting for is there now: it goes on by itself, once, in the chat it was asked in. */
    fun goOn(prompt: String) {
        if (!busy.value) currentRun.value.send(resumePrompt(prompt), emptyList(), emptyList(), speak = false, goesOn = true)
    }

    /** E13: what one of the open chat's jobs printed last; null when the engine cannot say. */
    suspend fun jobOutput(jobId: String): JobRpc.Output? = currentRun.value.jobOutput(jobId)

    /** E13: the user stops one of the open chat's jobs; its card turns "stopped" from the engine's own event. */
    fun killJob(jobId: String) = currentRun.value.killJob(jobId)

    private val _planArmed = MutableStateFlow(false)

    /** E13: the user turned plan mode on; the next message enters it. */
    val planArmed: StateFlow<Boolean> = _planArmed

    /** E13: on arms the next message (if the chat is not already planning); off leaves plan mode (/plan off). */
    fun setPlan(on: Boolean) {
        if (on) {
            _planArmed.value = !planMode.value
        } else {
            _planArmed.value = false
            if (planMode.value) currentRun.value.send(PlanPrompt.OFF, emptyList(), emptyList(), false)
        }
    }

    fun stop() = currentRun.value.stop()

    /** A notice in the open chat from outside a turn (UX bulgusu 4: a stale approval deep link). */
    fun noticeCurrent(
        text: String,
        isError: Boolean,
    ) = currentRun.value.notice(text, isError)

    /** Gece tasarımı A: takes back a message still waiting for the open chat's running turn. */
    fun unqueue(
        key: String,
        restore: (String) -> Unit,
    ) = currentRun.value.unqueue(key, restore)

    /** I/8: chats other than the open one that are working, for the tray above the composer. */
    val trayChats: StateFlow<List<TrayChat>> =
        combine(runList, currentRun) { list, cur -> list.filter { it !== cur } }
            .flatMapLatest { others ->
                if (others.isEmpty()) {
                    flowOf(emptyList())
                } else {
                    combine(
                        others.map { r ->
                            combine(r.busy, r.steps, r.taskSince) { b, st, since ->
                                if (b) TrayChat(r.trayKey, titleOf(r), st, since.takeIf { it > 0 } ?: r.turnStartedAt) else null
                            }
                        },
                    ) { rows -> rows.filterNotNull() }
                }
            }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** I/8: opens the working chat a tray row stands for. */
    fun openTray(key: String) {
        runList.value.firstOrNull { it.trayKey == key }?.let(::switchTo)
    }

    /** The user's full stop (D.14): every working chat, not only the open one, with the jobs they left in the background. */
    fun stopAll() = runList.value.forEach { it.stopWithJobs() }

    /** Boots the open chat's engine ahead of the first message (called when a chat screen comes up). */
    fun warmUp() = currentRun.value.prewarm()

    fun openMain(prewarm: Boolean = true) {
        if (isPersonal(current.value)) return
        runList.value.firstOrNull(::isPersonal)?.let {
            switchTo(it)
            return
        }
        mainSession?.let {
            open(it)
            return
        }
        val run = ChatRun(this, null, personal = true)
        switchTo(run)
        if (prewarm) run.prewarm()
    }

    /** From the home page into the one chat, with the model that was picked there; anywhere else it does nothing. */
    fun leaveHome() {
        val from = currentRun.value
        if (!from.home) return
        val picked = from.routeFlow.value
        openMain(prewarm = false)
        currentRun.value.let { if (it.routeFlow.value != picked) it.setRoute(picked) }
    }

    /** The home page. The one chat goes on where it is; its own model stands here too. */
    fun goHome(prewarm: Boolean = true) {
        if (isHome(currentRun.value)) return
        val route = runList.value.firstOrNull(::isPersonal)?.routeFlow?.value ?: mainSession?.let(sessionRoute)
        val run = ChatRun(this, null, home = true)
        run.setRoute(route)
        switchTo(run)
        if (prewarm) run.prewarm()
    }

    internal val threadTimes = context.getSharedPreferences("thread-times", Context.MODE_PRIVATE)

    fun turnTime(id: String): Long = threadTimes.getLong(id, 0L)

    /**
     * Opens an empty chat beside the one chat; only the user's own "new chat" does this. A busy chat keeps running in the background; an idle one is closed. The new chat's engine
     * starts right away except during activity launch, where it waits for the first frame.
     */
    fun newChat(prewarm: Boolean = true) {
        val run = ChatRun(this, null)
        switchTo(run)
        if (prewarm) run.prewarm()
    }

    /** Deletes a chat's transcript; a live run for it is ended first (the open chat becomes a new one). */
    fun delete(id: String) {
        if (id == mainSession) {
            mainSession = null
            prefs.edit().remove("main-thread").apply()
        }
        runList.value.firstOrNull { it.sessionId == id }?.let { run ->
            if (run === currentRun.value) goHome()
            run.end()
            run.release()
            runList.update { list -> list.filter { it !== run } }
        }
        turnInFlight.clear(id)
        scope.launch { history.delete(id) }
    }

    /** Chat name for the top bar: the user's name for it, else the first question. */
    fun titleOf(run: ChatRun): String = run.sessionId?.let(history::name) ?: run.title

    /** The open chat's project slug (Tasarım 5), or null. */
    fun currentProject(): String? = currentRun.value.project

    /** Puts the open chat in a project, or takes it out (null); a chat without an id yet links on its first turn. */
    fun setProject(slug: String?) {
        val run = currentRun.value
        run.project = slug
        run.sessionId?.let { history.setProject(it, slug) }
    }

    /** Currently open session id (null = a new chat not started yet). */
    fun currentSession(): String? = currentRun.value.sessionId

    /** Reopens a chat: the live one if it is still running, else its transcript (the next message resumes it). */
    fun open(id: String) {
        runList.value.firstOrNull { it.sessionId == id }?.let {
            switchTo(it)
            return
        }
        val run = ChatRun(this, id)
        switchTo(run)
        scope.launch { run.loadTranscript(id) }
    }

    /** The open chat's last user message, which can also be retried (D.13). */
    fun isLastUser(item: ChatItem.User): Boolean = currentRun.value.items.value.lastOrNull { it is ChatItem.User }?.let { it.key == item.key } == true

    /**
     * Edit or retry (D.13): the engine copies the open chat up to [messageId] into a new chat, which opens as
     * "<name> (branch)" with the source's model and gets [text]. The source chat stays in the drawer as it was.
     */
    fun branch(
        messageId: String,
        text: String,
        images: List<Pair<String, String>> = emptyList(),
        /** The fork could not start: gets [text] back so the composer can restore it (it was cleared on send). */
        onFailed: (String) -> Unit = {},
    ) {
        val source = currentRun.value
        val sourceId = source.sessionId
        if (sourceId == null || dshEngine == null || !source.isDsh) {
            onFailed(text)
            return
        }
        if (source.busy.value) {
            onFailed(text)
            return
        }
        val old = source.items.value.firstNotNullOfOrNull { (it as? ChatItem.User)?.takeIf { u -> u.messageId == messageId }?.text }
        scope.launch {
            val child = UUID.randomUUID().toString()
            val forked =
                try {
                    dshEngine.client().fork(sourceId, child, messageId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    DiagLog.error(TAG, "branch failed", e)
                    source.notice(context.getString(R.string.chat_branch_failed, e.message.orEmpty()), isError = true)
                    withContext(Dispatchers.Main) { onFailed(text) }
                    return@launch
                }
            dshHistory.copyPrefix(sourceId, child, forked.inherited, forked.closers)
            sessionRoute(sourceId)?.let { rememberSessionRoute(child, it) }
            // The one chat stays one: its edited copy takes its place, and the old one joins the other chats.
            val main = isPersonal(source)
            history.rename(child, branchTitle(history.name(sourceId), source.title) { context.getString(R.string.chat_branch_name, it) })
            val run = ChatRun(this@ChatSession, child, knownDsh = true, personal = main)
            if (main) {
                source.personal = false
                mainSession = child
                prefs.edit().putString("main-thread", child).apply()
            }
            withContext(Dispatchers.Main) { switchTo(run) }
            if (old != null && old != text) edits.edit().putString(child, EditMarks.encode(EditMarks.Edit(text, old))).apply()
            if (forked.inherited > 0) run.loadTranscript(child)
            run.send(text, images, emptyList(), false)
            run.applyEdit()
        }
    }

    /** Switch to a chat that is already running in the background. */
    fun focus(run: ChatRun) = switchTo(run)

    private fun switchTo(next: ChatRun) {
        val prev = currentRun.value
        if (prev === next) return
        val keepPrev = prev.busy.value
        if (!keepPrev) {
            prev.end()
            prev.release()
        }
        runList.update { list ->
            val all = (list.filter { it !== prev || keepPrev } + next).distinct().toMutableList()
            // Over the limit: close the oldest idle chats only; a busy chat is never dropped while it works.
            while (all.size > MAX_RUNS) {
                val idle = all.firstOrNull { it !== next && !it.busy.value } ?: break
                idle.end()
                idle.release()
                all.remove(idle)
            }
            all
        }
        currentRun.value = next
        prefs.edit().putString("session", next.sessionId).apply()
        if (keepPrev) DiagLog.log(TAG, "Chat ${prev.sessionId ?: "(new)"} keeps running in the background")
    }

    /** Skills and custom commands for the "/" palette: from the files on disk, then from the engine's init. */
    internal val commandList = MutableStateFlow<List<String>>(emptyList())
    val commands: StateFlow<List<String>> = commandList
    internal val mcpServerList = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    val mcpServers: StateFlow<List<Pair<String, String>>> = mcpServerList

    fun refreshCatalog() =
        scope.launch {
            val skills = skillCatalog.scan().map { it.name }
            commandList.update { (it + skills).distinct().sorted() }
        }

    /** Engine-visible path for /skill-yukle; never points inside protected dsh-home. */
    fun skillInstallPath(): String? = skillCatalog.writableDestination().path

    /** Restart idle chats so a newly added MCP server or skill is picked up; sessions continue. */
    fun reload() {
        runList.value.filter { !it.busy.value }.forEach { it.end() }
        refreshCatalog()
    }

    internal fun key() = "i${keys.incrementAndGet()}"

    internal fun speak(text: String) {
        // The controller owns the engine, foreground gate, audio focus and cleanup (ADR-0032).
        voice?.speak(text)
    }

    /** Records a raw dsh event so task runs appear in the same drawer/history as chats. */
    fun recordDshEvent(
        sessionId: String,
        event: JsonObject,
    ) {
        dshHistory.append(sessionId, event)
    }

    /** P0-05: the open chat's parked turn after an engine loss, for its Continue / Send again actions. */
    val interruptedTurn: StateFlow<InterruptedTurn?> =
        currentRun.flatMapLatest { it.interruptedTurn }.stateIn(scope, SharingStarted.Eagerly, null)

    fun continueInterrupted() = currentRun.value.continueInterrupted()

    fun resendInterrupted() = currentRun.value.resendInterrupted()

    /** The open chat's older-page cursor (perf item 6): byte offset, or null when nothing older remains. */
    val olderCursor: StateFlow<Long?> =
        currentRun.flatMapLatest { it.olderCursor }.stateIn(scope, SharingStarted.Eagerly, null)

    /** Loads the next older page of the open chat's transcript (scroll-up paging). */
    fun loadOlder() = currentRun.value.loadOlder()

    companion object {
        internal const val TAG = "chat"

        /** Events read for the first screen of a reopened chat; older ones page in on scroll-up. */
        internal const val INITIAL_EVENTS = 450

        /** Events per older page as the user scrolls up. */
        internal const val OLDER_PAGE_EVENTS = 200

        /** Visible-list window once older pages are in: paging grows past the live-only cap of 300. */
        internal const val WINDOW_CAP = 900

        /** Chats kept alive at once (current + background). */
        private const val MAX_RUNS = 4
        const val DEFAULT_EFFORT = "medium"

        /** Minimum gap between two redraws of a streaming reply (about two frames at 60 Hz). */
        internal const val STREAM_FRAME_NS = 33_000_000L
    }

    var backupRoutes: () -> List<DshRoute> = { emptyList() } // ROADMAP 3b-1; set by the app

    /** ADR-0071: the offline on-device fallback; the setting is read fresh so the switch applies at once. */
    internal var offlineFallback: OfflineFallbackRunner? =
        OfflineFallbackRunner(
            MlKitNanoTextModel(),
            { AndroidNetworkProbe(context).isOnline() },
            { AppSettings(context).offlineNanoFallback.value },
            { context.getString(R.string.nano_offline_label) },
        )

    var visionRoute: () -> DshRoute? = { null } // ROADMAP 3b-2; set by the app

    /** Whether a model sees pictures; null = not known. */
    var sees: (DshRoute) -> Boolean? = { null }

    /** Learning-memory auto recall/extraction (öğrenen hafıza), wired by the app; null = off. */
    var memoryAuto: MemoryAuto? = null

    /** A learning suggestion under a reply: save or dismiss it (the chat's Kaydet/Yoksay). */
    fun resolveLearned(
        noticeKey: String,
        save: Boolean,
        beside: Boolean = false,
    ) = currentRun.value.resolveLearned(noticeKey, save, beside)

    /** The memory recall and turn prefixing of the open chat (the local recall by default). */
    private val chatRecall =
        ChatRecall(
            scope,
            { memoryAuto },
            object : ChatRecall.Sink {
                override fun prefixLine(): String = turnPrefix()

                override fun clearPlanArmed() {
                    _planArmed.value = false
                }

                override fun send(
                    text: String,
                    images: List<Pair<String, String>>,
                    attachments: List<String>,
                    speak: Boolean,
                ) {
                    currentRun.value.send(text, images, attachments, speak)
                }
            },
        )

    /** "Öğrendim: …", or the old and the new text side by side when it contradicts a saved memory. */
    internal fun learnedText(candidate: MemoryCandidate): String =
        if (candidate.replacesText.isBlank()) {
            context.getString(R.string.learned_suggestion, candidate.text)
        } else {
            context.getString(R.string.learned_change, candidate.replacesText, candidate.text)
        }

    /** A task-run learning suggestion in the open chat, resolved exactly like a chat's own. */
    fun addLearnedSuggestion(candidate: MemoryCandidate) {
        currentRun.value.notice(
            learnedText(candidate),
            isError = false,
            actionArg = encodeSuggestionArg(candidate),
        )
    }

    /** Recent backup failovers (Stitch 32): route keys and reason kinds only, seven days on this device. */
    val failoverHistory = FailoverHistoryStore(File(context.filesDir, "failover-history.json"))

    /** The failover recorder behind [failoverHistory]: mid-turn switches and gate picks. */
    private val failoverRecorder = FailoverRecorder(failoverHistory)

    /** One switch to a backup route: from/to route keys and the reason kind, never error text. */
    internal val onFailover = failoverRecorder.onFailover

    /** A credential-gated first pick (withBackup): the primary was blocked, so the reason kind is AUTH. */
    internal val recordGateFailover = failoverRecorder.recordGateFailover

    init {
        // Recovery checks that this chat is still selected before resuming its read.
        val initial = currentRun.value
        initial.sessionId?.let { id -> scope.launch { initial.loadTranscript(id) } }
    }
}

/** P0-05: a turn parked after an engine loss; [sessionId] is the chat's engine session, kept across restarts. */
data class InterruptedTurn(val sessionId: String?)
