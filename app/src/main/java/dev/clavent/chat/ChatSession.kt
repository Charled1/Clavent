package dev.clavent.chat

import android.content.Context
import dev.clavent.R
import dev.clavent.diag.ContentRedaction
import dev.clavent.diag.DiagLog
import dev.clavent.engine.EngineCrashLoopException
import dev.clavent.settings.AppSettings
import dev.clavent.tools.files.AgentFolder
import dev.clavent.trace.TraceRecorder
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.atomic.AtomicLong

/**
 * Chats on the embedded dsh engine: each chat is a [ChatRun] with its own session on that engine.
 * Starting or opening another chat leaves a busy one running in the background (e.g. a conversation loop), so a new
 * chat never cancels an old chat's task. Permission questions go to phone-mcp's `approve` tool (ADR-0010).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatSession(
    private val context: Context,
    private val speakEnabled: () -> Boolean = { true },
    /** Called once when a turn ends, with what it used (M-8): wired to the usage meter at app startup. */
    private val onTurnEnd: (engine: String, model: String, costUsd: Double?, tokens: Long) -> Unit = { _, _, _, _ -> },
    /** The embedded dsh engine (EngineConnection); null where it is not wired. */
    private val dshEngine: dev.clavent.engine.DshEngine? = null,
    /** Selected model route for new dsh chats/tasks. */
    private val dshRoute: () -> dev.clavent.engine.DshRoute = { dev.clavent.engine.DshRoute.DEFAULT },
    /** How each dsh turn on the selected route ended: Settings shows "ready" only after a success. */
    private val onTurnOutcome: (dev.clavent.engine.TurnOutcome?) -> Unit = {},
    /** Why a new dsh turn must not start (a string resource: no key, signed out), or null. */
    private val credentialCheck: suspend (dev.clavent.engine.DshRoute) -> Int? = { null },
    /** A dsh chat's own model route (D.13); null = the Settings default ([dshRoute]). */
    private val sessionRoute: (String) -> dev.clavent.engine.DshRoute? = { null },
    private val rememberSessionRoute: (String, dev.clavent.engine.DshRoute?) -> Unit = { _, _ -> },
    /** A saved route can still run (its provider is set up); otherwise the chat falls back to the default. */
    private val routeUsable: (dev.clavent.engine.DshRoute) -> Boolean = { true },
    /** Which chat turn owns phone calls and approval cards (audit C.11): a new turn and Stop move it on. */
    private val chatTurns: dev.clavent.mcp.ChatTurns = dev.clavent.mcp.ChatTurns.shared,
    private val trace: TraceRecorder? = null,
    private val voice: dev.clavent.voice.VoiceController? = null,
    /** The decision model (ADR-0037): the turn's request for the screen tools, and chat-only turns (D4). */
    private val decisions: dev.clavent.decision.DecisionHub? = null,
    /** Saved routes (İş 4b): each dsh turn is recorded; a chosen route is replayed before the message goes out. */
    private val navPaths: dev.clavent.navpaths.NavPaths? = null,
) {
    // A reader that dies when a process is closed must never take the app down with it.
    private val scope =
        CoroutineScope(
            SupervisorJob() + Dispatchers.IO +
                CoroutineExceptionHandler {
                        _,
                        e,
                    ->
                    DiagLog.error(TAG, "chat coroutine", e)
                },
        )
    private val prefs = context.getSharedPreferences("chat", Context.MODE_PRIVATE)

    /** Tasarım 5 · düzenleme: branch session id → the edit that opened it (new text, old text). */
    private val edits = context.getSharedPreferences("chat_edits", Context.MODE_PRIVATE)

    private fun editOf(sessionId: String?): EditMarks.Edit? = sessionId?.let { edits.getString(it, null) }?.let(EditMarks::decode)

    private val keys = AtomicLong()

    /** The app's own log of dsh chats (the engine's store cannot be listed): drawer entries and transcripts. */
    private val dshHistory = DshHistory(java.io.File(context.filesDir, "dsh-log"))

    /** Item 28: each running dsh turn leaves a record on disk; a leftover means the process died mid-turn. */
    private val turnInFlight = TurnInFlightStore(java.io.File(context.filesDir, "turn-in-flight"))

    /** App-side skill catalog (the dsh skill roots). */
    private val skillCatalog = SkillCatalog(context.filesDir)

    val history =
        ChatHistory(
            java.io.File(context.filesDir, "chat_meta.properties"),
            dshHistory,
            // A5 (ADR-0066): the old proot rootfs home, read-only — legacy transcripts stay readable
            // through ChatHistory, but no engine ever starts from them.
            legacyHome = java.io.File(java.io.File(context.filesDir, "rootfs"), "root"),
            opencode =
                dev.clavent.chat.OpenCodeHistory(
                    java.io.File(
                        java.io.File(context.filesDir, "rootfs/root/.local/share/opencode"),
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
    private val _replies = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val replies: SharedFlow<String> = _replies

    private val _runs = MutableStateFlow<List<ChatRun>>(emptyList())

    /** Every chat with a live or recently used run (the current one included). */
    val runs: StateFlow<List<ChatRun>> = _runs

    private val _current =
        MutableStateFlow(
            ChatRun(prefs.getString("session", null)).also { r ->
                _runs.value = listOf(r)
                r.sessionId?.let { id -> scope.launch { r.loadTranscript(id) } }
            },
        )
    val current: StateFlow<ChatRun> = _current

    /** The personal agent's chat. Only a chat begun as the personal agent becomes it; an ordinary chat never does. */
    var mainSession: String? = prefs.getString("main-thread", null)
        private set

    fun isPersonal(run: ChatRun): Boolean = run.personal || (run.sessionId != null && run.sessionId == mainSession)

    private var lastExpiredSeen = -1
    private var lastStaleSeen = -1

    /**
     * Approval expiry/stale notices land in the open chat (UX bulguları 4/5). Set once by the app after
     * construction (like [turnPrefix]); setting it starts the collectors.
     */
    var approvals: dev.clavent.policy.ApprovalCenter? = null
        set(value) {
            field = value
            if (value != null) bindApprovalNotices(value)
        }

    // UX bulguları 5/4: an approval that timed out — or a tap on a notification whose approval died with the
    // process — used to vanish silently. Both now leave a notice (with an action) in the open chat.
    private fun bindApprovalNotices(ap: dev.clavent.policy.ApprovalCenter) {
        scope.launch {
            ap.expired.collect { ex ->
                if (ex != null && ex.id != lastExpiredSeen) {
                    lastExpiredSeen = ex.id
                    _current.value.notice(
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
                    _current.value.notice(context.getString(R.string.approval_stale), isError = true)
                }
            }
        }
    }

    val items: StateFlow<List<ChatItem>> = _current.flatMapLatest { it.items }.stateIn(scope, SharingStarted.Eagerly, emptyList())
    val busy: StateFlow<Boolean> = _current.flatMapLatest { it.busy }.stateIn(scope, SharingStarted.Eagerly, false)

    /** E13: the current chat is in plan mode. */
    val planMode: StateFlow<Boolean> = _current.flatMapLatest { it.planMode }.stateIn(scope, SharingStarted.Eagerly, false)

    /** UX bulgusu 1: the engine is retrying its provider call (shown as "retrying (n/max)" while a turn runs). */
    val retrying: StateFlow<StreamEvent.Retrying?> =
        _current.flatMapLatest { it.retrying }.stateIn(scope, SharingStarted.Eagerly, null)

    /** Gece tasarımı C: the open chat's subagent cards while its turn runs. */
    val subagents: StateFlow<List<SubagentCard>> =
        _current.flatMapLatest { it.subagents }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Stitch 33: every subagent row of the open chat's turn (all depths), for the agent tree. */
    val subagentRows: StateFlow<List<SubagentRow>> =
        _current.flatMapLatest { it.subagentRows }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Stitch 33: the subagents the user stopped in the open chat's turn. */
    val stoppedSubagentIds: StateFlow<Set<String>> =
        _current.flatMapLatest { it.stoppedSubagentIds }.stateIn(scope, SharingStarted.Eagerly, emptySet())

    /** Gece tasarımı C: the user stops one subagent of the open chat; the main task goes on with its partial work. */
    fun stopSubagent(id: String) = _current.value.stopSubagent(id)

    /** Some chat (current or background) is working: drives the bubble. */
    val anyBusy: StateFlow<Boolean> =
        _runs.flatMapLatest { list ->
            if (list.isEmpty()) flowOf(false) else combine(list.map { it.busy }) { b -> b.any { it } }
        }.stateIn(scope, SharingStarted.Eagerly, false)

    /** What the working chats are at, step by step, for the bubble. */
    val work: StateFlow<ChatWork> =
        _runs.flatMapLatest { list ->
            if (list.isEmpty()) flowOf(ChatWork()) else combine(list.map { r -> combine(r.busy, r.work) { b, w -> b to w } }) { chatWork(it.toList()) }
        }.stateIn(scope, SharingStarted.Eagerly, ChatWork())

    /** How each turn of any chat ended. */
    private val _ends = MutableSharedFlow<TurnEnd>(extraBufferCapacity = 8)
    val ends: SharedFlow<TurnEnd> = _ends

    /** The todo list progress of a working chat (current or background), for the bubble. */
    val steps: StateFlow<StreamEvent.Steps?> =
        _runs.flatMapLatest { list ->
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
    var quickRoute: (dev.clavent.engine.DshRoute) -> dev.clavent.engine.DshRoute = { it }

    fun send(
        text: String,
        images: List<Pair<String, String>> = emptyList(),
        attachments: List<String> = emptyList(),
        speak: Boolean = false,
    ) {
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

    /** E13: what one of the open chat's jobs printed last; null when the engine cannot say. */
    suspend fun jobOutput(jobId: String): JobRpc.Output? = _current.value.jobOutput(jobId)

    /** E13: the user stops one of the open chat's jobs; its card turns "stopped" from the engine's own event. */
    fun killJob(jobId: String) = _current.value.killJob(jobId)

    private val _planArmed = MutableStateFlow(false)

    /** E13: the user turned plan mode on; the next message enters it. */
    val planArmed: StateFlow<Boolean> = _planArmed

    /** E13: on arms the next message (if the chat is not already planning); off leaves plan mode (/plan off). */
    fun setPlan(on: Boolean) {
        if (on) {
            _planArmed.value = !planMode.value
        } else {
            _planArmed.value = false
            if (planMode.value) _current.value.send("/plan off", emptyList(), emptyList(), false)
        }
    }

    fun stop() = _current.value.stop()

    /** A notice in the open chat from outside a turn (UX bulgusu 4: a stale approval deep link). */
    fun noticeCurrent(
        text: String,
        isError: Boolean,
    ) = _current.value.notice(text, isError)

    /** Gece tasarımı A: takes back a message still waiting for the open chat's running turn. */
    fun unqueue(
        key: String,
        restore: (String) -> Unit,
    ) = _current.value.unqueue(key, restore)

    /** I/8: chats other than the open one that are working, for the tray above the composer. */
    val trayChats: StateFlow<List<TrayChat>> =
        combine(_runs, _current) { list, cur -> list.filter { it !== cur } }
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
        _runs.value.firstOrNull { it.trayKey == key }?.let(::switchTo)
    }

    /** The user's full stop (D.14): every working chat, not only the open one, with the jobs they left in the background. */
    fun stopAll() = _runs.value.forEach { it.stopWithJobs() }

    /** Boots the open chat's engine ahead of the first message (called when a chat screen comes up). */
    fun warmUp() = _current.value.prewarm()

    fun openMain(prewarm: Boolean = true) {
        if (isPersonal(current.value)) return
        _runs.value.firstOrNull(::isPersonal)?.let {
            switchTo(it)
            return
        }
        mainSession?.let {
            open(it)
            return
        }
        val run = ChatRun(null, personal = true)
        switchTo(run)
        if (prewarm) run.prewarm()
    }

    private val threadTimes = context.getSharedPreferences("thread-times", Context.MODE_PRIVATE)

    fun turnTime(id: String): Long = threadTimes.getLong(id, 0L)

    /**
     * Opens an empty chat. A busy chat keeps running in the background; an idle one is closed. The new chat's engine
     * starts right away except during activity launch, where it waits for the first frame.
     */
    fun newChat(prewarm: Boolean = true) {
        val run = ChatRun(null)
        switchTo(run)
        if (prewarm) run.prewarm()
    }

    /** Deletes a chat's transcript; a live run for it is ended first (the open chat becomes a new one). */
    fun delete(id: String) {
        if (id == mainSession) {
            mainSession = null
            prefs.edit().remove("main-thread").apply()
        }
        _runs.value.firstOrNull { it.sessionId == id }?.let { run ->
            if (run === _current.value) newChat()
            run.end()
            run.release()
            _runs.update { list -> list.filter { it !== run } }
        }
        turnInFlight.clear(id)
        scope.launch { history.delete(id) }
    }

    /** Chat name for the top bar: the user's name for it, else the first question. */
    fun titleOf(run: ChatRun): String = run.sessionId?.let(history::name) ?: run.title

    /** The open chat's project slug (Tasarım 5), or null. */
    fun currentProject(): String? = _current.value.project

    /** Puts the open chat in a project, or takes it out (null); a chat without an id yet links on its first turn. */
    fun setProject(slug: String?) {
        val run = _current.value
        run.project = slug
        run.sessionId?.let { history.setProject(it, slug) }
    }

    /** Currently open session id (null = a new chat not started yet). */
    fun currentSession(): String? = _current.value.sessionId

    /** Reopens a chat: the live one if it is still running, else its transcript (the next message resumes it). */
    fun open(id: String) {
        _runs.value.firstOrNull { it.sessionId == id }?.let {
            switchTo(it)
            return
        }
        val run = ChatRun(id)
        switchTo(run)
        scope.launch { run.loadTranscript(id) }
    }

    /** The open chat's last user message, which can also be retried (D.13). */
    fun isLastUser(item: ChatItem.User): Boolean =
        _current.value.items.value.lastOrNull { it is ChatItem.User }?.let { it.key == item.key } == true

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
        val source = _current.value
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
            val child = java.util.UUID.randomUUID().toString()
            val forked =
                try {
                    dshEngine.client().fork(sourceId, child, messageId)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    DiagLog.error(TAG, "branch failed", e)
                    source.notice(context.getString(R.string.chat_branch_failed, e.message.orEmpty()), isError = true)
                    kotlinx.coroutines.withContext(Dispatchers.Main) { onFailed(text) }
                    return@launch
                }
            dshHistory.copyPrefix(sourceId, child, forked.inherited, forked.closers)
            sessionRoute(sourceId)?.let { rememberSessionRoute(child, it) }
            history.rename(child, branchTitle(history.name(sourceId), source.title) { context.getString(R.string.chat_branch_name, it) })
            val run = ChatRun(child, knownDsh = true)
            kotlinx.coroutines.withContext(Dispatchers.Main) { switchTo(run) }
            if (old != null && old != text) edits.edit().putString(child, EditMarks.encode(EditMarks.Edit(text, old))).apply()
            if (forked.inherited > 0) run.loadTranscript(child)
            run.send(text, images, emptyList(), false)
            run.applyEdit()
        }
    }

    /** Switch to a chat that is already running in the background. */
    fun focus(run: ChatRun) = switchTo(run)

    private fun switchTo(next: ChatRun) {
        val prev = _current.value
        if (prev === next) return
        val keepPrev = prev.busy.value
        if (!keepPrev) {
            prev.end()
            prev.release()
        }
        _runs.update { list ->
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
        _current.value = next
        prefs.edit().putString("session", next.sessionId).apply()
        if (keepPrev) DiagLog.log(TAG, "Chat ${prev.sessionId ?: "(new)"} keeps running in the background")
    }

    /** Skills and custom commands for the "/" palette: from the files on disk, then from the engine's init. */
    private val _commands = MutableStateFlow<List<String>>(emptyList())
    val commands: StateFlow<List<String>> = _commands
    private val _mcpServers = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    val mcpServers: StateFlow<List<Pair<String, String>>> = _mcpServers

    fun refreshCatalog() =
        scope.launch {
            val skills = skillCatalog.scan().map { it.name }
            _commands.update { (it + skills).distinct().sorted() }
        }

    /** Engine-visible path for /skill-yukle; never points inside protected dsh-home. */
    fun skillInstallPath(): String? = skillCatalog.writableDestination().path

    /** Restart idle chats so a newly added MCP server or skill is picked up; sessions continue. */
    fun reload() {
        _runs.value.filter { !it.busy.value }.forEach { it.end() }
        refreshCatalog()
    }

    private fun key() = "i${keys.incrementAndGet()}"

    private fun speak(text: String) {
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

    /** One chat: its own dsh session, items and session id. */
    inner class ChatRun(
        initialSession: String?,
        knownDsh: Boolean = false,
        /** Begun as the personal agent, before it has a session. */
        internal val personal: Boolean = false,
    ) {
        @Volatile var sessionId: String? = initialSession
            private set

        /**
         * This chat's key in the shared turn registry (audit C.11): fixed at first use — the session id
         * when known, else a run-local key — so begin, Stop and expiry always agree on the same chat even
         * before the engine reports its session id.
         */
        @Volatile private var turnOwnerKey: String? = null

        private fun turnOwner(): String {
            return turnOwnerKey ?: (sessionId ?: "run-${System.identityHashCode(this)}").also { turnOwnerKey = it }
        }

        /**
         * A session made by a removed engine: it has no dsh log, so it opens read-only — nothing starts for it
         * and a send is refused with the legacy notice. A branch child ([knownDsh]) is a dsh session even
         * before its first event lands in the log.
         */
        private val legacy = initialSession != null && !knownDsh && !dshHistory.has(initialSession)

        /** This chat runs on the embedded dsh engine. */
        private val dshChat = !legacy && dshEngine != null

        private val _items = MutableStateFlow<List<ChatItem>>(emptyList())
        val items: StateFlow<List<ChatItem>> = _items
        private val _busy = MutableStateFlow(false)
        val busy: StateFlow<Boolean> = _busy

        /** G1/D1: per-turn identity owning [_busy]; late completions of older turns cannot clear a newer turn. */
        private val turnGate = TurnGate()

        /** Finishes the turn [id] (send-path failure); busy survives while another turn is current. */
        private fun endTurnBusy(id: Long) {
            if (turnGate.finish(id)) releaseTurnResources()
            _busy.value = turnGate.isActive()
        }

        /** Finishes the turn an engine event belongs to (stopped turn first); returns it and whether it was stopped. */
        private fun finishTurnFromEvent(): Pair<Long, Boolean>? {
            val id = turnGate.peekStopped() ?: turnGate.current().takeIf { it != 0L } ?: return null
            val stopped = turnGate.wasStopped(id)
            if (turnGate.finish(id)) releaseTurnResources()
            _busy.value = turnGate.isActive()
            return id to stopped
        }

        /** The agent's todo list progress in this turn, for the bubble (spec 2026-11-28-bubble-steps-design §2). */
        private val _steps = MutableStateFlow<StreamEvent.Steps?>(null)
        val steps: StateFlow<StreamEvent.Steps?> = _steps

        /** The tool calls of this chat's last turn; a streamed word changes nothing here. */
        val work = _items.map(::turnTools).distinctUntilChanged().map(::turnWork)

        /** I/8: when this turn's todo list first appeared (0 = none yet), for the task card's clock and summary. */
        private val _taskSince = MutableStateFlow(0L)
        val taskSince: StateFlow<Long> = _taskSince

        /** I/8: when the running turn started, for the tray's order. */
        @Volatile var turnStartedAt = 0L

        /** I/8: identifies this run in the tray (a new chat has no session id yet). */
        val trayKey = "run-" + System.identityHashCode(this)

        /** E13: the engine reports this chat is in plan mode (dsh plan/mode). */
        private val _planMode = MutableStateFlow(false)
        val planMode: StateFlow<Boolean> = _planMode

        /** UX bulgusu 1: the latest engine retry of this turn's provider call; null once real output arrives. */
        private val _retrying = MutableStateFlow<StreamEvent.Retrying?>(null)
        val retrying: StateFlow<StreamEvent.Retrying?> = _retrying

        /** The subagents of this chat's running turn: polled from the engine, stopped by the user. */
        private val subagentWatcher =
            SubagentWatcher(
                scope,
                { dshEngine },
                { sessionId },
                _busy,
                { res -> add(ChatItem.Notice(key(), context.getString(res), isError = true)) },
            )

        val subagents: StateFlow<List<SubagentCard>> = subagentWatcher.cards
        val subagentRows: StateFlow<List<SubagentRow>> = subagentWatcher.rows
        val stoppedSubagentIds: StateFlow<Set<String>> = subagentWatcher.stoppedIds

        fun stopSubagent(agentId: String) = subagentWatcher.stop(agentId)

        /** This chat's own model choice (D.13); null follows the Settings default. */
        private val routeState = MutableStateFlow(initialSession?.let(sessionRoute))
        val routeFlow: StateFlow<dev.clavent.engine.DshRoute?> = routeState
        private val pendingRoute = PendingRoute()

        /** This chat is a dsh chat (the per-chat model picker applies). */
        val isDsh get() = dshChat

        /** A5: this chat was made by a removed engine; the screen shows its archived transcript read-only. */
        val isLegacy get() = legacy

        /** The route this chat's next turn uses. */
        fun route(): dev.clavent.engine.EffectiveRoute =
            dev.clavent.engine.effectiveRoute(routeState.value, dshRoute(), routeUsable)

        /** The user picked a model for this chat only (null: back to the default). A running turn uses it from its next step. */
        fun setRoute(route: dev.clavent.engine.DshRoute?) {
            routeState.value = route
            pendingRoute.set(sessionId, route, rememberSessionRoute)
            val run = dsh
            if (run != null && run.busy) {
                val now = route().route
                scope.launch { runCatching { run.applyRoute(now) } }
            }
        }

        /** The session id became known: a choice made before it is written now. */
        private fun sessionKnown(id: String) {
            if (mainSession == null && personal) {
                mainSession = id
                prefs.edit().putString("main-thread", id).apply()
            }
            pendingRoute.flush(id, rememberSessionRoute)
            project?.let { if (history.project(id) != it) history.setProject(id, it) }
        }

        /** The project (Tasarım 5) this chat belongs to; a new chat can join one before its first message. */
        @Volatile var project: String? = initialSession?.let(history::project)

        /** First thing the user asked, for the drawer while no transcript title exists yet. */
        val title: String get() = _items.value.filterIsInstance<ChatItem.User>().firstOrNull()?.text?.let(::displayPrompt)?.take(60) ?: ""

        @Volatile private var speakNext = false

        /** The route of the dsh turn running now, for its outcome (D.13). */
        internal fun screenRoute() = if (_busy.value) turnRoute ?: route().route else route().route

        @Volatile private var turnRoute: dev.clavent.engine.DshRoute? = null

        /** This chat's trace bookkeeping: the open trace, its tool times and its steps. */
        private val turnTrace = TurnTrace(trace, AppSettings.ENGINE_DSH)

        fun send(
            text: String,
            images: List<Pair<String, String>>,
            attachments: List<String>,
            speak: Boolean,
        ) {
            if (!dshChat) {
                // A legacy session (or no engine wired): read-only, and no process ever starts for it.
                add(ChatItem.Notice(key(), context.getString(R.string.legacy_engine_disabled), isError = true))
                _busy.value = turnGate.isActive()
                return
            }
            if (text.isBlank() && images.isEmpty()) return
            val userKey = key()
            val previousReply = (_items.value.lastOrNull { it is ChatItem.Assistant } as? ChatItem.Assistant)?.text
            val midTask = dev.clavent.decision.DecisionRules.midTask(_items.value)
            // Gece tasarımı A: sent during a dsh run, it waits for the turn's next step ("Sırada") until the engine takes it.
            add(ChatItem.User(userKey, text, attachments, queued = dsh?.busy == true))
            turnTrace.open(text.ifBlank { context.getString(R.string.trace_untitled) })
            _steps.value = null // G1/D1: this send owns busy until its own completion path finishes it.
            val myTurn = turnGate.begin()
            parkedTurn.clear()
            _busy.value = true
            turnStartedAt = System.currentTimeMillis()
            hadActivity = false
            speakNext = speak
            val message = if (speak) "$text\n\n(Sesli soruldu: yanıtı kısa ve sesli okunabilir yaz.)" else text
            subagentWatcher.watch()
            if (dsh?.busy == true) {
                // A steer into the running turn: that turn already passed the check.
                sendDshTurn(message, images, text, previousReply, midTask = midTask)
                return
            }
            scope.launch {
                // In order: a second message must not overtake the first while it is being checked.
                dshGate.withLock {
                    // D.13: this chat's own route (or the default); an image turn uses the Görme role (3b-2).
                    val eff = route().withVisionRoute(images.isNotEmpty(), visionRoute()) { routeUsable(it) }
                    if (eff.fellBack) {
                        add(ChatItem.Notice(key(), context.getString(R.string.chat_route_fell_back)))
                        setRoute(null)
                    }
                    val (picked, block) =
                        backupGate.withBackup(
                            if (quick) quickRoute(eff.route) else eff.route,
                            runCatching { credentialCheck(eff.route) }.getOrNull(),
                        )
                    if (!turnGate.isCurrent(myTurn)) return@withLock // stopped while being checked: nothing is sent
                    if (block != null) {
                        add(ChatItem.Notice(key(), context.getString(block), isError = true))
                        turnTrace.finish(isError = true)
                        endTurnBusy(myTurn)
                    } else {
                        // A new turn: this chat's earlier cards/calls are no longer its request.
                        chatTurns.begin(turnOwner())
                        offlineTurn.sendChatTurn(
                            ChatTurnArgs(message, images, text, previousReply, picked, midTask),
                            myTurn,
                        )
                    }
                }
            }
        }

        /** Boots the engine before the first message; a legacy chat has no engine to boot. */
        fun prewarm() {
            if (!dshChat) return
            val e = dshEngine ?: return
            scope.launch { runCatching { e.client() }.onFailure { DiagLog.error(TAG, "dsh prewarm", it) } }
        }

        /** Orders the credential check and the send of new dsh turns. */
        private val dshGate = kotlinx.coroutines.sync.Mutex()

        /** This chat on the embedded dsh engine; made on first use (its event subscription starts then). */
        @Volatile private var dsh: ChatDshRun? = null

        /** dsh tool call id -> item key, touched only by the dsh event collector. */
        private val dshToolKeys = HashMap<String, String>()

        private fun dshRun(): ChatDshRun =
            synchronized(this) {
                dsh ?: ChatDshRun(
                    checkNotNull(dshEngine),
                    scope,
                    sessionId,
                    object : ChatDshRun.Sink {
                        override fun event(e: StreamEvent) = onStreamEvent(e, dshToolKeys)

                        override fun notice(
                            res: Int,
                            isError: Boolean,
                        ) = add(ChatItem.Notice(key(), context.getString(res), isError))

                        override fun failed(e: Throwable) {
                            DiagLog.error(TAG, "dsh send failed", e)
                            val text =
                                if (e is EngineCrashLoopException) {
                                    context.getString(R.string.engine_crash_loop_chat)
                                } else {
                                    context.getString(R.string.chat_dsh_start_failed, e.message.orEmpty())
                                }
                            add(ChatItem.Notice(key(), text, isError = true))
                            onTurnOutcome(outcome(stopped = false, isError = true, error = e.message))
                            turnTrace.finish(isError = true)
                            finishTurnFromEvent()
                        }

                        override fun interrupted() = parkedTurn.park(sessionId)

                        override fun continuePrompt(): String {
                            val checkpoint = turnCheckpoint(_items.value)
                            val prompt = context.getString(R.string.chat_engine_continue_prompt)
                            if (checkpoint.empty) return resumePrompt(prompt)
                            return resumePrompt(
                                prompt,
                                context.getString(
                                    R.string.field_checkpoint,
                                    checkpoint.returned,
                                    checkpoint.failed,
                                    checkpoint.unknown,
                                ),
                                context.getString(R.string.field_verify),
                            )
                        }

                        override fun fallback(
                            to: dev.clavent.engine.DshRoute,
                            reason: dev.clavent.engine.FailoverReason,
                            error: String?,
                        ) = backupGate.onFallback(to, reason, error)
                    },
                    history = dshHistory,
                    onChatOnlyOverridden = { decisions?.stats?.recordChatOnlyOverridden() },
                    network = AndroidNetworkProbe(context),
                ).also {
                    it.inFlight = turnInFlight
                    it.failoverSource = BackupFailoverSource(backupRoutes, routeUsable, credentialCheck, onFailover)
                    dsh = it
                }
            }

        /** The decision model judging this chat's turns (D4): chat-only holds and route replays. */
        private val turnJudge =
            ChatTurnJudge(
                scope,
                object : ChatTurnJudge.Sink {
                    override fun decisions(): dev.clavent.decision.DecisionHub? = decisions

                    override fun navPaths(): dev.clavent.navpaths.NavPaths? = navPaths

                    override fun dshRun(): ChatDshRun = this@ChatRun.dshRun()

                    override fun trySend(block: () -> Unit) = this@ChatRun.trySend(block)

                    override fun sendToRun(
                        run: ChatDshRun,
                        message: String,
                        images: List<Pair<String, String>>,
                        chatOnly: Boolean,
                        route: dev.clavent.engine.DshRoute?,
                    ) = this@ChatRun.sendToRun(run, message, images, chatOnly, route)

                    override fun notice(text: String) = add(ChatItem.Notice(key(), text))

                    override fun text(
                        res: Int,
                        vararg args: Any,
                    ): String = context.getString(res, *args)

                    override fun quantityText(
                        res: Int,
                        count: Int,
                    ): String = context.resources.getQuantityString(res, count, count)
                },
            )

        /** One dsh message (turn or steer); preset is workspace-write, tool calls go through DshApprovals. */
        private fun sendDshTurn(
            message: String,
            images: List<Pair<String, String>>,
            text: String,
            previousReply: String?,
            /** The turn's route (D.13); null for a steer, which keeps the running turn's route. */
            route: dev.clavent.engine.DshRoute? = null,
            midTask: Boolean = false,
        ) {
            if (route != null) turnRoute = route
            turnJudge.send(message, images, JudgeInput(text, previousReply, midTask), route)
        }

        /** The chat is dropped from the live list: its dsh event subscription ends (the engine keeps running). */
        fun release() =
            synchronized(this) {
                turnJudge.cancelJudge()
                dsh?.close()
                dsh = null
            }

        /** Anything the turn produced (text or tool use): only such a stop is worth a wrap-up (M-10). */
        @Volatile private var hadActivity = false

        /** The wrap-up turn itself is in flight; its own stop must not wrap up again (M-10). */
        @Volatile private var wrappingUp = false

        /** The reply being streamed: its item key and the text so far. Touched only by the dsh event collector. */
        private var liveKey: String? = null
        private val liveText = StringBuilder()
        private var livePublishedAt = 0L

        /** The last finished assistant text of the turn; a dsh Done carries no reply text. */
        @Volatile private var lastReplyText: String? = null

        /**
         * Gece tasarımı A: takes back the waiting message [key]; [restore] gets its text for the composer. A message the
         * engine already took stays (it is no longer waiting). [stop] below interrupts the turn instead.
         */
        fun unqueue(
            key: String,
            restore: (String) -> Unit,
        ) {
            val item = _items.value.firstOrNull { it is ChatItem.User && it.key == key } as? ChatItem.User ?: return
            val id = item.messageId ?: return
            if (!item.queued) return
            val run = dsh ?: return
            scope.launch {
                if (run.unqueue(id)) {
                    _items.update { removeUser(it, key) }
                    restore(item.text)
                } else {
                    _items.update { markDelivered(it, id) }
                }
            }
        }

        fun stop() {
            // G1/D1: stopping is scoped to the current turn; a second stop is a no-op.
            val stoppedTurn = turnGate.stopCurrent() ?: return
            chatTurns.end(turnOwner())
            val judging = turnJudge.isJudging()
            turnJudge.cancelJudge()
            if (dsh?.busy != true && judging) {
                // Stopped while the decision model was still judging the message: it is never sent.
                endRoute(false)
                endTurnBusy(stoppedTurn)
                _ends.tryEmit(TurnEnd.STOPPED)
                add(ChatItem.Notice(key(), context.getString(R.string.chat_stopped)))
                turnTrace.finish(stopped = true)
                return
            }
            dsh?.takeIf { it.busy }?.let { run ->
                // dsh has no per-session cancel: the engine stops, ChatDshRun ends the turn with a Done (stopped
                // path below), and the next message restarts the engine and resumes the session.
                run.stop()
                return
            }
            end()
            _ends.tryEmit(TurnEnd.STOPPED)
            add(ChatItem.Notice(key(), context.getString(R.string.chat_stopped)))
        }

        /** Ends the chat's background jobs, then the turn under way. A turn the user starts meanwhile is left alone. */
        fun stopWithJobs() {
            val busyNow = _busy.value
            val jobs = runningJobs(_items.value).map { it.id }
            if (jobs.isEmpty()) {
                if (busyNow) stop()
                return
            }
            scope.launch {
                chatJobs.killAll(jobs)
                if (busyNow) stop()
            }
        }

        fun end() {
            if (_busy.value) chatTurns.end(turnOwner())
            // A chat closed mid-turn on dsh: only stopping the engine ends its run.
            dsh?.takeIf { it.busy }?.stop()
            if (_busy.value) turnTrace.finish(stopped = true)
            turnGate.close().also { releaseTurnResources() }
            _busy.value = false
        }

        fun loadTranscript(id: String) {
            val (page, built) = history.loadPage(id, null, INITIAL_EVENTS).let { it to mutableListOf<ChatItem>() }
            val toolKeys = HashMap<String, String>()
            page.first.forEach { e ->
                when (e) {
                    is StreamEvent.UserText ->
                        built += ChatItem.User(key(), ContentRedaction.text(e.text), messageId = e.id)
                    is StreamEvent.Text -> built += ChatItem.Assistant(key(), ContentRedaction.text(e.text))
                    is StreamEvent.ToolUse ->
                        key().let {
                                k ->
                            toolKeys[e.id] = k
                            built += ChatItem.Tool(k, e.name.removePrefix("mcp__phone__"), ContentRedaction.text(e.summary))
                        }
                    is StreamEvent.ToolResult ->
                        toolKeys[e.toolUseId]?.let { k ->
                            val i = built.indexOfFirst { it.key == k }
                            if (i >= 0) {
                                val redacted = dev.clavent.mcp.clipToolResult(ContentRedaction.text(e.text), 4000)
                                built[i] = (built[i] as ChatItem.Tool).copy(result = redacted, isError = e.isError)
                            }
                        }
                    is StreamEvent.Reasoning -> built += ChatItem.Reasoning(key(), e.text)
                    // A job saved as running may have ended with the engine; Task 3's job list says what is still alive.
                    is StreamEvent.Job -> {
                        val merged =
                            upsertJob(
                                built,
                                if (e.info.running) e.info.copy(status = JobInfo.UNKNOWN) else e.info,
                                ::key,
                            )
                        built.clear()
                        built.addAll(merged)
                    }
                    is StreamEvent.PlanMode -> _planMode.value = e.active
                    else -> Unit
                }
            }
            _items.update { live -> evictImagesOverBudget((markInterimReplies(built) + live).takeLast(WINDOW_CAP)) }
            _olderCursor.value = page.second
            applyEdit().also { if (built.any { it is ChatItem.Job }) refreshJobs() }
            restoreInterrupted(id)
            if (parkedTurn.turn.value != null) _steps.value = interruptedSteps(page.first)
        }

        /** Item 28: re-parks this chat's turn when it was in flight as the app process died. */
        private fun restoreInterrupted(id: String) = parkedTurn.restore(id)

        /** Marks the message this branch was opened with as edited ("Düzenlendi"), if it was. */
        fun applyEdit() {
            val edit = editOf(sessionId) ?: return
            _items.update { EditMarks.apply(it, edit) }
        }

        /** The engine jobs of this chat (E13): output, stopping one, and the job-list reconciliation. */
        private val chatJobs =
            ChatJobs(
                scope,
                object : ChatJobs.Sink {
                    override fun sessionId(): String? = sessionId

                    override fun engine(): dev.clavent.engine.DshEngine? = dshEngine

                    override fun text(res: Int): String = context.getString(res)

                    override fun notice(
                        text: String,
                        isError: Boolean,
                    ) = this@ChatRun.notice(text, isError)

                    override fun updateItems(transform: (List<ChatItem>) -> List<ChatItem>) {
                        _items.update(transform)
                    }

                    override fun nextKey(): String = key()
                },
            )

        /** E13: what one of this chat's jobs printed last; null when the engine cannot say. */
        suspend fun jobOutput(jobId: String): JobRpc.Output? = chatJobs.jobOutput(jobId)

        /** E13: the user stops one of this chat's jobs; its card turns "stopped" from the engine's own event. */
        fun killJob(jobId: String) = chatJobs.killJob(jobId)

        /** E13: a reopened chat asks the engine which of its jobs still run. */
        fun refreshJobs() = chatJobs.refreshJobs()

        /** The user's stop failed: the card follows the engine's job list, so a job it no longer has stops counting. */
        fun onJobStopFailed(jobId: String) = chatJobs.onJobStopFailed(jobId)

        /** One dsh engine event. */
        private fun onStreamEvent(
            e: StreamEvent,
            toolKeys: HashMap<String, String>,
        ) {
            val quietEvent =
                when (e) {
                    is StreamEvent.Init,
                    is StreamEvent.UserText,
                    is StreamEvent.UserMessageId,
                    is StreamEvent.UserDelivered,
                    is StreamEvent.Retrying,
                    -> true
                    else -> false
                }
            if (!quietEvent) hadActivity = true
            // UX bulgusu 1: a retry notice lives only until the next real event; it is never a chat row.
            _retrying.value = e as? StreamEvent.Retrying
            when (e) {
                is StreamEvent.Init -> {
                    sessionId = e.sessionId
                    sessionKnown(e.sessionId)
                    turnTrace.step("engine", "dsh", e.sessionId)
                    if (_current.value === this) prefs.edit().putString("session", e.sessionId).apply()
                    if (e.slashCommands.isNotEmpty()) _commands.value = e.slashCommands.distinct().sorted()
                    if (e.mcpServers.isNotEmpty()) _mcpServers.value = e.mcpServers
                }
                is StreamEvent.UserText -> Unit
                is StreamEvent.UserMessageId -> {
                    threadTimes.edit().putLong(e.id, System.currentTimeMillis()).apply()
                    _items.update { assignMessageId(it, e.id) }
                }
                is StreamEvent.UserDelivered -> _items.update { markDelivered(it, e.id) }
                is StreamEvent.Steps -> {
                    _steps.value = e.takeIf { it.total > 0 }
                    if (e.total > 0 && _taskSince.value == 0L) _taskSince.value = System.currentTimeMillis()
                }
                is StreamEvent.Delta -> streamDelta(e.text)
                is StreamEvent.Text -> {
                    // The finished block replaces what was streamed for it; without streaming it is new.
                    val k = liveKey
                    liveKey = null
                    liveText.setLength(0)
                    lastReplyText = e.text
                    if (k != null) setAssistant(k, e.text) else add(ChatItem.Assistant(key(), e.text))
                }
                is StreamEvent.ToolUse -> {
                    flushLive()
                    // Item 1: a step follows the text just flushed — it was status, not the answer.
                    _items.update { markRepliesInterim(it) }
                    val k = key()
                    toolKeys[e.id] = k
                    val summary = ContentRedaction.text(e.summary)
                    turnTrace.toolStart(e.id, e.name.removePrefix("mcp__phone__"), summary)
                    add(ChatItem.Tool(k, e.name.removePrefix("mcp__phone__"), summary))
                }
                is StreamEvent.ToolResult ->
                    toolKeys[e.toolUseId]?.let { k ->
                        val text = ContentRedaction.text(e.text)
                        // Parse the written file from the RAW result: redaction
                        // mangles hex-looking file names (chart-389368bc.png
                        // becomes chart-[redacted:verification_code]bc.png),
                        // which would point the card at a file that does not exist.
                        // Only media/file tools produce cards; meta steps such as
                        // task_done merely mention paths in their summary prose.
                        val fileRefFor = { toolName: String -> if (toolName in MEDIA_FILE_TOOLS) toolFileFromText(e.text) else null }
                        turnTrace.toolResult(e.toolUseId, text, e.isError)
                        _items.update { list ->
                            list.map {
                                if (it is ChatItem.Tool && it.key == k) {
                                    val fileRef = fileRefFor(it.name)
                                    it.copy(
                                        result = dev.clavent.mcp.clipToolResult(text, 4000),
                                        isError = e.isError,
                                        image = e.image,
                                        filePath = fileRef?.first,
                                        fileMime = fileRef?.second,
                                    )
                                } else {
                                    it
                                }
                            }.let(::evictImagesOverBudget)
                        }
                    }
                is StreamEvent.Reasoning -> {
                    flushLive()
                    _items.update { markRepliesInterim(it) }
                    add(ChatItem.Reasoning(key(), e.text))
                }
                is StreamEvent.Retrying -> Unit // shown from [_retrying] while the turn runs
                is StreamEvent.PlanMode -> _planMode.value = e.active
                is StreamEvent.Job -> _items.update { upsertJob(it, e.info, ::key).takeLast(WINDOW_CAP) }
                is StreamEvent.Done -> {
                    _items.update { clearQueued(it) }
                    flushLive()
                    finishTurn(e)
                }
            }
        }

        /** Grows the reply on screen as it is written, at most once per frame or so however fast the pieces arrive. */
        private fun streamDelta(piece: String) {
            liveText.append(piece)
            val now = System.nanoTime()
            if (liveKey != null && now - livePublishedAt < STREAM_FRAME_NS) return
            livePublishedAt = now
            val text = liveText.toString()
            val k = liveKey
            if (k == null) {
                key().let {
                    liveKey = it
                    add(ChatItem.Assistant(it, text))
                }
            } else {
                setAssistant(k, text)
            }
        }

        /** Shows whatever was streamed but not yet drawn, and closes the streamed block. */
        private fun flushLive() {
            val k = liveKey ?: return
            setAssistant(k, liveText.toString())
            liveKey = null
            liveText.setLength(0)
        }

        private fun setAssistant(
            k: String,
            text: String,
        ) = _items.update { list ->
            // The streamed reply is almost always the last item: look from the end.
            val i = list.indexOfLast { it.key == k }
            if (i < 0 || (list[i] as? ChatItem.Assistant)?.text == text) {
                list
            } else {
                // Copy, don't rebuild: a streamed block keeps its flags/media when its text is replaced.
                val current = list[i] as? ChatItem.Assistant
                list.toMutableList().also { it[i] = current?.copy(text = text) ?: ChatItem.Assistant(k, text) }
            }
        }

        private fun outcome(
            stopped: Boolean,
            isError: Boolean,
            error: String?,
        ): dev.clavent.engine.TurnOutcome? {
            return dev.clavent.engine.turnOutcome(
                dshChat,
                stopped,
                isError,
                error,
                dev.clavent.engine.routeKey(turnRoute ?: route().route),
            )
        }

        /** Ends route recording for this turn; the window closes at once, the save runs in the background. */
        private fun endRoute(success: Boolean) {
            val nav = navPaths ?: return
            scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { nav.endTurn(success) }
        }

        /**
         * The turn's last tool image/file (chart, document, video) moves onto the final
         * reply so it stays visible after the step cards fold (the grouped job card above it
         * keeps its own). Without a media tool, an existing /sdcard file named in the reply
         * is promoted instead (promoteLastToolMediaToReply). Step cards keep their own.
         */
        private fun promoteLastToolMedia() {
            _items.update { list ->
                promoteLastToolMediaToReply(list) { path -> AgentFolder.current(java.io.File(path)).isFile }.let(::evictImagesOverBudget)
            }
        }

        private fun finishTurn(e: StreamEvent.Done) {
            parkedTurn.clear()
            // Item 1: settle the turn's shape — only its last reply is the answer.
            _items.update { markInterimReplies(it) }
            e.sessionId?.let {
                sessionId = it
                sessionKnown(it)
            }
            val lastSteps = _steps.value
            val taskStarted = _taskSince.value
            _steps.value = null
            _taskSince.value = 0L
            // G1/D1: this Done finishes the stopped turn when one is pending, else the
            // current turn; busy clears only when no newer turn is active.
            val stopped = finishTurnFromEvent()?.second ?: false
            // The usage meter (M-8): one row per turn.
            val used = turnRoute ?: route().route
            onTurnEnd(used.provider, used.model, e.costUsd, e.tokens)
            turnTrace.finish(e.tokens, e.costUsd, e.isError, stopped = stopped)
            val evidence = turnEvidence(_items.value)
            val uncertain = evidence.needsCheck
            val unconfirmed = evidence.selfCheck?.unconfirmed
            val doubt =
                listOfNotNull(context.getString(R.string.task_result_check), unconfirmed).joinToString("\n")
            val summary = taskSummary(key(), lastSteps, taskStarted, System.currentTimeMillis(), stopped)
            summary
                ?.copy(needsCheck = uncertain || e.isError, checked = evidence.selfCheck != null, unconfirmed = unconfirmed)
                ?.let(::add)
            if (uncertain && summary == null && !stopped && !e.isError) {
                add(ChatItem.Notice(key(), doubt, isError = true))
            }
            endRoute(!e.isError && !stopped && !uncertain)
            val errorText = e.failure?.let(context::getString) ?: e.text
            onTurnOutcome(outcome(stopped, e.isError, errorText))
            if (e.models.isNotEmpty()) DiagLog.log(TAG, "Turn done on ${e.models.joinToString()}")
            promoteLastToolMedia()
            // E9: a skill_propose this turn saved a draft: say so where the user is, with an Open action.
            skillDraftsSavedInLastTurn(_items.value).forEach { name ->
                add(
                    ChatItem.Notice(
                        key(),
                        context.getString(R.string.skill_draft_saved_notice, name),
                        action = NoticeAction.OPEN_SKILL_DRAFT,
                        actionArg = name,
                    ),
                )
            }
            gapsWrittenInLastTurn(_items.value).forEach { (id, name) ->
                add(ChatItem.Notice(key(), context.getString(R.string.gap_notice, name), action = NoticeAction.OPEN_GAP, actionArg = id))
            }
            toolsProposedInLastTurn(_items.value).forEach { (id, name) ->
                add(ChatItem.Notice(key(), context.getString(R.string.own_notice, name), action = NoticeAction.OPEN_TOOL, actionArg = id))
            }
            // G1/D5: compute (and always clear) the reply here, before the stopped
            // branch returns — a stopped turn's streamed text must not leak into the
            // next turn's announcement.
            _ends.tryEmit(turnEnd(stopped, e.isError, uncertain, _items.value))
            val reply = turnReply(e.text, lastReplyText, stopped)
            lastReplyText = null
            if (stopped) {
                maybeWrapUp()
                add(ChatItem.Notice(key(), context.getString(R.string.chat_stopped)))
                speakNext = false
                return
            }
            wrappingUp = false
            if (e.isError) {
                val (text, action) = providerErrorMessage(context, e)
                add(ChatItem.Notice(key(), text, isError = true, action = action))
            }
            val announcement = if (uncertain) doubt else reply
            if (announcement.isNotBlank()) _replies.tryEmit(announcement)
            if (speakNext && announcement.isNotBlank() && speakEnabled()) speak(announcement)
            speakNext = false
            if (!e.isError && !uncertain) learning.maybeExtract(reply)
            // A background chat that finished its task no longer needs its run.
            if (_current.value !== this) {
                end()
                release()
                _runs.update { list -> list.filter { it !== this } }
            }
        }

        /** P0-05: this chat's turn parked after an engine loss; Continue / Send again resume it. */
        private val parkedTurn =
            ChatParkedTurn(
                object : ChatParkedTurn.Sink {
                    override fun restoreParkedTurn(): Boolean = dshRun().restoreParkedTurn()

                    override fun addInterruptedNotice() {
                        add(
                            ChatItem.Notice(
                                key(),
                                context.getString(R.string.engine_turn_interrupted_app_closed),
                                isError = true,
                            ),
                        )
                    }

                    override fun finishParkedTurn() {
                        turnTrace.finish(isError = true)
                        onTurnOutcome(outcome(stopped = false, isError = true, error = null))
                        finishTurnFromEvent()
                        _ends.tryEmit(TurnEnd.FAILED)
                    }

                    override fun isParked(): Boolean = dsh?.isParked() == true

                    override fun continueTurn(): Boolean = dsh?.continueTurn() == true

                    override fun resendTurn(): Boolean = dsh?.resendTurn() == true

                    override fun beginResumeTurn(): Long {
                        val myTurn = turnGate.begin()
                        _busy.value = true
                        return myTurn
                    }

                    override fun markTurnResumed() {
                        hadActivity = false
                        turnStartedAt = System.currentTimeMillis()
                        // The kept list shows again at once, its clock from here.
                        _taskSince.value = if (_steps.value == null) 0L else turnStartedAt
                    }

                    override fun startResumedTurn() {
                        val text = _items.value.filterIsInstance<ChatItem.User>().lastOrNull()?.text.orEmpty()
                        turnTrace.open(text.ifBlank { context.getString(R.string.trace_untitled) })
                        chatTurns.begin(turnOwner())
                        subagentWatcher.watch()
                    }

                    override fun endTurnBusy(myTurn: Long) = this@ChatRun.endTurnBusy(myTurn)
                },
                turnInFlight,
                dshChat,
            )

        val interruptedTurn: StateFlow<InterruptedTurn?> = parkedTurn.turn

        /** Continue the parked turn (P0-05): resumes the kept turn without a new user row. */
        fun continueInterrupted() = parkedTurn.continueInterrupted()

        /** Send the parked turn again (P0-05): delivers the kept message once, never a duplicate row. */
        fun resendInterrupted() = parkedTurn.resendInterrupted()

        /** A synchronous send failure ends the turn instead of leaving busy on (no Done would ever come). */
        private fun trySend(send: () -> Unit) {
            try {
                send()
            } catch (e: Exception) {
                failTurn(e)
            }
        }

        private fun sendToRun(
            run: ChatDshRun,
            message: String,
            images: List<Pair<String, String>>,
            chatOnly: Boolean,
            route: dev.clavent.engine.DshRoute?,
        ) = trySend {
            run.send(message, images, if (chatOnly) dev.clavent.decision.chatOnlyMode() else null, route)
        }

        /** Ends the current turn after a send-path failure; a no-op when no turn is outstanding. */
        private fun failTurn(e: Throwable) {
            val finished = finishTurnFromEvent() ?: return
            DiagLog.error(TAG, "dsh send failed", e)
            val text = context.getString(R.string.chat_dsh_start_failed, e.message.orEmpty())
            add(ChatItem.Notice(key(), text, isError = true))
            _ends.tryEmit(if (finished.second) TurnEnd.STOPPED else TurnEnd.FAILED)
            onTurnOutcome(outcome(finished.second, isError = true, error = e.message))
            turnTrace.finish(isError = true)
        }

        private fun add(item: ChatItem) = _items.update { evictImagesOverBudget((it + item).takeLast(WINDOW_CAP)) }

        /** A notice in this chat from outside a turn (D.13: a branch that could not be made; UX bulguları 4/5). */
        fun notice(
            text: String,
            isError: Boolean,
            action: NoticeAction? = null,
            actionArg: String? = null,
        ) = add(ChatItem.Notice(key(), text, isError, action, actionArg))

        /** M-10: a stopped turn that had done something gets a one-line wrap-up — the anchor a later "continue" uses. */
        private fun maybeWrapUp() {
            if (wrappingUp) {
                wrappingUp = false
            } else if (wrapsUpAfterStop(dshChat, hadActivity)) {
                wrappingUp = true
                scope.launch {
                    delay(400)
                    send(context.getString(R.string.chat_wrapup_prompt), emptyList(), emptyList(), speak = false)
                }
            }
        }

        /** Byte offset where the oldest loaded transcript page starts; null when nothing older remains. */
        private val _olderCursor = MutableStateFlow<Long?>(null)
        val olderCursor: StateFlow<Long?> = _olderCursor

        @Volatile private var loadingOlder = false

        /** Pages one older chunk of this chat's transcript into the top of the visible list (scroll-up). */
        fun loadOlder() {
            val cursor = _olderCursor.value ?: return
            if (loadingOlder) return
            loadingOlder = true
            scope.launch {
                try {
                    val id = sessionId ?: return@launch
                    val page = history.loadPage(id, cursor, OLDER_PAGE_EVENTS)
                    if (page.first.isNotEmpty()) {
                        val older = buildChatItems(page.first, ::key)
                        _items.update { live ->
                            evictImagesOverBudget((markInterimReplies(older + live)).takeLast(WINDOW_CAP))
                        }
                    }
                    _olderCursor.value = page.second
                } finally {
                    loadingOlder = false
                }
            }
        }

        /** This chat's turn ended (Done, park, failure, stop, close): release what it opened, once. */
        private fun releaseTurnResources() {
            dev.clavent.mcp.TurnResources.shared.releaseTurn(turnOwner())
        }

        /** The credential gate and mid-turn failover notes of this chat's turns (3b-1). */
        private val backupGate =
            ChatBackupGate(
                { backupRoutes() },
                routeUsable,
                credentialCheck,
                object : ChatBackupGate.Sink {
                    override fun text(
                        res: Int,
                        vararg args: Any,
                    ): String = context.getString(res, *args)

                    override fun notice(line: String) = add(ChatItem.Notice(key(), line))

                    override fun recordOutcome(outcome: dev.clavent.engine.TurnOutcome?) = onTurnOutcome(outcome)

                    override fun recordFailedAttempt(error: String?) {
                        onTurnOutcome(outcome(stopped = false, isError = true, error = error))
                    }

                    override fun switchTurnRoute(route: dev.clavent.engine.DshRoute) {
                        turnRoute = route
                    }

                    override fun recordGateSwitch(
                        from: dev.clavent.engine.DshRoute,
                        to: dev.clavent.engine.DshRoute,
                    ) = recordGateFailover(from, to)
                },
            )

        /** Post-turn learning of this chat (öğrenen hafıza): extraction and suggestion resolving. */
        private val learning =
            ChatLearning(
                scope,
                { memoryAuto },
                object : ChatLearning.Sink {
                    override fun lastUserText(): String? = lastUserText(_items.value)

                    override fun showSuggestion(candidate: dev.clavent.memory.MemoryCandidate) {
                        add(
                            ChatItem.Notice(
                                key(),
                                learnedText(candidate),
                                actionArg = dev.clavent.memory.encodeSuggestionArg(candidate),
                            ),
                        )
                    }

                    override fun items(): List<ChatItem> = _items.value

                    override fun removeItem(itemKey: String) {
                        _items.update { list -> list.filterNot { it.key == itemKey } }
                    }
                },
            )

        /** Kaydet/Yoksay on a learning suggestion notice: save (merge-aware) or drop it. */
        fun resolveLearned(
            noticeKey: String,
            save: Boolean,
            beside: Boolean = false,
        ) = learning.resolve(noticeKey, save, beside)

        /** The offline fallback of this chat's new turns (ADR-0071): Nano answers offline only. */
        private val offlineTurn =
            ChatOfflineTurn(
                object : ChatOfflineTurn.Sink {
                    override fun isTurnCurrent(myTurn: Long): Boolean = turnGate.isCurrent(myTurn)

                    override fun addAssistantReply(text: String) = add(ChatItem.Assistant(key(), text))

                    override fun emitReply(text: String) {
                        _ends.tryEmit(TurnEnd.ANSWERED)
                        _replies.tryEmit(text)
                    }

                    override fun shouldSpeak(): Boolean = speakNext && speakEnabled()

                    override fun speakReply(text: String) = speak(text)

                    override fun clearSpeakNext() {
                        speakNext = false
                    }

                    override fun finishTrace() = turnTrace.finish()

                    override fun endTurnBusy(myTurn: Long) = this@ChatRun.endTurnBusy(myTurn)

                    override fun sendDshTurn(args: ChatTurnArgs) =
                        trySend {
                            this@ChatRun.sendDshTurn(
                                args.message,
                                args.images,
                                args.text,
                                args.previousReply,
                                args.route,
                                midTask = args.midTask,
                            )
                        }
                },
                { offlineFallback },
            )
    }

    /** P0-05: the open chat's parked turn after an engine loss, for its Continue / Send again actions. */
    val interruptedTurn: StateFlow<InterruptedTurn?> =
        _current.flatMapLatest { it.interruptedTurn }.stateIn(scope, SharingStarted.Eagerly, null)

    fun continueInterrupted() = _current.value.continueInterrupted()

    fun resendInterrupted() = _current.value.resendInterrupted()

    /** The open chat's older-page cursor (perf item 6): byte offset, or null when nothing older remains. */
    val olderCursor: StateFlow<Long?> =
        _current.flatMapLatest { it.olderCursor }.stateIn(scope, SharingStarted.Eagerly, null)

    /** Loads the next older page of the open chat's transcript (scroll-up paging). */
    fun loadOlder() = _current.value.loadOlder()

    companion object {
        private const val TAG = "chat"

        /** Events read for the first screen of a reopened chat; older ones page in on scroll-up. */
        private const val INITIAL_EVENTS = 450

        /** Events per older page as the user scrolls up. */
        private const val OLDER_PAGE_EVENTS = 200

        /** Visible-list window once older pages are in: paging grows past the live-only cap of 300. */
        private const val WINDOW_CAP = 900

        /** Chats kept alive at once (current + background). */
        private const val MAX_RUNS = 4
        const val DEFAULT_EFFORT = "medium"

        /** Minimum gap between two redraws of a streaming reply (about two frames at 60 Hz). */
        private const val STREAM_FRAME_NS = 33_000_000L
    }

    var backupRoutes: () -> List<dev.clavent.engine.DshRoute> = { emptyList() } // ROADMAP 3b-1; set by the app

    /** ADR-0071: the offline on-device fallback; the setting is read fresh so the switch applies at once. */
    internal var offlineFallback: OfflineFallbackRunner? =
        OfflineFallbackRunner(
            MlKitNanoTextModel(),
            { AndroidNetworkProbe(context).isOnline() },
            { AppSettings(context).offlineNanoFallback.value },
            { context.getString(R.string.nano_offline_label) },
        )

    var visionRoute: () -> dev.clavent.engine.DshRoute? = { null } // ROADMAP 3b-2; set by the app

    /** Learning-memory auto recall/extraction (öğrenen hafıza), wired by the app; null = off. */
    var memoryAuto: dev.clavent.memory.MemoryAuto? = null

    /** A learning suggestion under a reply: save or dismiss it (the chat's Kaydet/Yoksay). */
    fun resolveLearned(
        noticeKey: String,
        save: Boolean,
        beside: Boolean = false,
    ) = _current.value.resolveLearned(noticeKey, save, beside)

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
                    _current.value.send(text, images, attachments, speak)
                }
            },
        )

    /** "Öğrendim: …", or the old and the new text side by side when it contradicts a saved memory. */
    private fun learnedText(candidate: dev.clavent.memory.MemoryCandidate): String =
        if (candidate.replacesText.isBlank()) {
            context.getString(R.string.learned_suggestion, candidate.text)
        } else {
            context.getString(R.string.learned_change, candidate.replacesText, candidate.text)
        }

    /** A task-run learning suggestion in the open chat, resolved exactly like a chat's own. */
    fun addLearnedSuggestion(candidate: dev.clavent.memory.MemoryCandidate) {
        _current.value.notice(
            learnedText(candidate),
            isError = false,
            actionArg = dev.clavent.memory.encodeSuggestionArg(candidate),
        )
    }

    /** Recent backup failovers (Stitch 32): route keys and reason kinds only, seven days on this device. */
    val failoverHistory = FailoverHistoryStore(java.io.File(context.filesDir, "failover-history.json"))

    /** The failover recorder behind [failoverHistory]: mid-turn switches and gate picks. */
    private val failoverRecorder = FailoverRecorder(failoverHistory)

    /** One switch to a backup route: from/to route keys and the reason kind, never error text. */
    private val onFailover = failoverRecorder.onFailover

    /** A credential-gated first pick (withBackup): the primary was blocked, so the reason kind is AUTH. */
    private val recordGateFailover = failoverRecorder.recordGateFailover
}

/** P0-05: a turn parked after an engine loss; [sessionId] is the chat's engine session, kept across restarts. */
data class InterruptedTurn(val sessionId: String?)
