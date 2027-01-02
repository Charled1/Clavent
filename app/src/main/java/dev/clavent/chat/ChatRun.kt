package dev.clavent.chat

import dev.clavent.R
import dev.clavent.decision.DecisionHub
import dev.clavent.decision.DecisionRules
import dev.clavent.decision.chatOnlyMode
import dev.clavent.diag.ContentRedaction
import dev.clavent.diag.DiagLog
import dev.clavent.engine.DshEngine
import dev.clavent.engine.DshRoute
import dev.clavent.engine.EffectiveRoute
import dev.clavent.engine.FailoverReason
import dev.clavent.engine.PrivateRecords
import dev.clavent.engine.ReadRecovery
import dev.clavent.engine.TurnOutcome
import dev.clavent.engine.effectiveRoute
import dev.clavent.engine.mayReadOn
import dev.clavent.mcp.TurnResources
import dev.clavent.mcp.clipToolResult
import dev.clavent.memory.MemoryCandidate
import dev.clavent.memory.encodeSuggestionArg
import dev.clavent.navpaths.NavPaths
import dev.clavent.settings.AppSettings
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the chat answers itself, without a model. */
private val OWN_COMMANDS = listOf("/agent ", "/bridge ", "/local ", "/route ")

/** One chat: its own dsh session, items and session id. */
class ChatRun internal constructor(
    internal val chat: ChatSession,
    initialSession: String?,
    knownDsh: Boolean = false,
    /** The one chat, before it has a session; an edit hands this on to the chat that takes its place. */
    @Volatile internal var personal: Boolean = false,
    /** What stands open behind the home page: nobody writes in it, the first word goes to the one chat. */
    internal val home: Boolean = false,
) {
    internal val context = chat.context
    internal val scope = chat.scope
    private val history get() = chat.history

    internal fun key() = chat.key()

    @Volatile var sessionId: String? = initialSession
        internal set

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
    private val legacy = initialSession != null && !knownDsh && !chat.dshHistory.has(initialSession)

    /** This chat runs on the embedded dsh engine. */
    internal val dshChat = !legacy && chat.dshEngine != null

    internal val itemList = MutableStateFlow<List<ChatItem>>(emptyList())
    val items: StateFlow<List<ChatItem>> = itemList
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
    internal fun finishTurnFromEvent(): Pair<Long, Boolean>? {
        val id = turnGate.peekStopped() ?: turnGate.current().takeIf { it != 0L } ?: return null
        val stopped = turnGate.wasStopped(id)
        if (turnGate.finish(id)) releaseTurnResources()
        _busy.value = turnGate.isActive()
        return id to stopped
    }

    /** The agent's todo list progress in this turn, for the bubble (spec 2026-11-28-bubble-steps-design §2). */
    internal val stepState = MutableStateFlow<StreamEvent.Steps?>(null)
    val steps: StateFlow<StreamEvent.Steps?> = stepState

    /** The tool calls of this chat's last turn; a streamed word changes nothing here. */
    val work = itemList.map(::turnTools).distinctUntilChanged().map(::turnWork)

    /** I/8: when the turn that keeps a todo list started (0 = no list yet), for the task card's clock and summary. */
    internal val taskSinceAt = MutableStateFlow(0L)
    val taskSince: StateFlow<Long> = taskSinceAt

    /** I/8: when the running turn started, for the tray's order. */
    @Volatile var turnStartedAt = 0L

    /** I/8: identifies this run in the tray (a new chat has no session id yet). */
    val trayKey = "run-" + System.identityHashCode(this)

    /** E13: the engine reports this chat is in plan mode (dsh plan/mode). */
    internal val planModeOn = MutableStateFlow(false)
    val planMode: StateFlow<Boolean> = planModeOn

    /** UX bulgusu 1: the latest engine retry of this turn's provider call; null once real output arrives. */
    internal val retryingNow = MutableStateFlow<StreamEvent.Retrying?>(null)
    val retrying: StateFlow<StreamEvent.Retrying?> = retryingNow

    /** How far the running turn is, and what it repeats; the last turn's stays until the next one begins. */
    internal val paceNow = MutableStateFlow<StreamEvent.Pace?>(null)
    val pace: StateFlow<StreamEvent.Pace?> = paceNow

    /** The subagents of this chat's running turn: polled from the engine, stopped by the user. */
    private val subagentWatcher =
        SubagentWatcher(
            scope,
            { chat.dshEngine },
            { sessionId },
            _busy,
            { res -> add(ChatItem.Notice(key(), context.getString(res), isError = true)) },
        )

    val subagents: StateFlow<List<SubagentCard>> = subagentWatcher.cards
    val subagentRows: StateFlow<List<SubagentRow>> = subagentWatcher.rows
    val stoppedSubagentIds: StateFlow<Set<String>> = subagentWatcher.stoppedIds

    fun stopSubagent(agentId: String) = subagentWatcher.stop(agentId)

    /** This chat's own model choice (D.13); null follows the Settings default. */
    private val routeState = MutableStateFlow(initialSession?.let(chat.sessionRoute))
    val routeFlow: StateFlow<DshRoute?> = routeState
    private val pendingRoute = PendingRoute()

    /** This chat is a dsh chat (the per-chat model picker applies). */
    val isDsh get() = dshChat

    /** A5: this chat was made by a removed engine; the screen shows its archived transcript read-only. */
    val isLegacy get() = legacy

    /** The route this chat's next turn uses. */
    fun route(): EffectiveRoute = effectiveRoute(routeState.value, chat.dshRoute(), chat.routeUsable)

    /** The user picked a model for this chat only (null: back to the default). The next message uses it. */
    fun setRoute(route: DshRoute?) {
        routeState.value = route
        pendingRoute.set(sessionId, route, chat.rememberSessionRoute)
    }

    /** The session id became known: a choice made before it is written now. */
    internal fun sessionKnown(id: String) {
        if (chat.mainSession == null && personal) {
            chat.mainSession = id
            chat.prefs.edit().putString("main-thread", id).apply()
        }
        pendingRoute.flush(id, chat.rememberSessionRoute)
        project?.let { if (history.project(id) != it) history.setProject(id, it) }
    }

    /** The project (Tasarım 5) this chat belongs to; a new chat can join one before its first message. */
    @Volatile var project: String? = initialSession?.let(history::project)

    /** First thing the user asked, for the drawer while no transcript title exists yet. */
    val title: String get() = itemList.value.filterIsInstance<ChatItem.User>().firstOrNull()?.text?.let(::displayPrompt)?.take(60) ?: ""

    @Volatile internal var speakNext = false

    /** The route of the dsh turn running now, for its outcome (D.13). */
    internal fun screenRoute() = if (_busy.value) turnRoute ?: route().route else route().route

    internal var estimate: String? = null

    @Volatile internal var turnRoute: DshRoute? = null

    /** This chat's trace bookkeeping: the open trace, its tool times and its steps. */
    internal val turnTrace = TurnTrace(chat.trace, AppSettings.ENGINE_DSH)

    fun send(
        text: String,
        images: List<Pair<String, String>>,
        attachments: List<String>,
        speak: Boolean,
        goesOn: Boolean = false,
    ) {
        if (!dshChat) {
            // A legacy session (or no engine wired): read-only, and no process ever starts for it.
            add(ChatItem.Notice(key(), context.getString(R.string.legacy_engine_disabled), isError = true))
            _busy.value = turnGate.isActive()
            return
        }
        if (text.isBlank() && images.isEmpty()) return
        val userKey = key()
        val previousReply = (itemList.value.lastOrNull { it is ChatItem.Assistant } as? ChatItem.Assistant)?.text
        val midTask = DecisionRules.midTask(itemList.value)
        // Gece tasarımı A: sent during a dsh run, it waits for the turn's next step ("Sırada") until the engine takes it.
        // goesOn: the app's own word that the last question can go on (ADR-0152), no message of the user's appears.
        if (text != PlanPrompt.OFF && !goesOn) add(ChatItem.User(userKey, text, attachments, queued = dsh?.busy == true))
        turnTrace.open(displayPrompt(text).ifBlank { context.getString(R.string.trace_untitled) })
        paceNow.value = null
        stepState.value = null // G1/D1: this send owns busy until its own completion path finishes it.
        val myTurn = turnGate.begin()
        parkedTurn.clear()
        _busy.value = true
        // A message into a running turn does not start its clock anew.
        if (dsh?.busy != true) turnStartedAt = System.currentTimeMillis()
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
                if (images.isEmpty() && attachments.isEmpty() && OWN_COMMANDS.any { text.startsWith(it) }) {
                    if (!turnGate.isCurrent(myTurn)) return@withLock
                    val reply =
                        try {
                            if (text.startsWith("/agent ")) {
                                if (chat.turnPrefix().isNotBlank()) {
                                    context.getString(R.string.agent_action_blocked)
                                } else {
                                    context.handleAgent(text) { turnGate.isCurrent(myTurn) }
                                }
                            } else if (text.startsWith("/bridge ")) {
                                if (chat.turnPrefix().isNotBlank()) {
                                    context.getString(R.string.local_unsupported)
                                } else {
                                    chat.bridgeSample(sessionId.orEmpty(), text.trim()) ?: context.getString(R.string.bridge_usage)
                                }
                            } else if (text.startsWith("/local ask ")) {
                                val read = chat.offlineFallback?.clockRead(text.removePrefix("/local ask "), chat.turnPrefix().isNotBlank())
                                if (read == null) {
                                    context.getString(R.string.local_nano_missing)
                                } else {
                                    context.getString(R.string.local_read, read)
                                }
                            } else {
                                when (text.trim()) {
                                    "/local time" -> context.getString(R.string.local_read, java.time.LocalTime.now().withNano(0).toString())
                                    "/local date" -> context.getString(R.string.local_read, java.time.LocalDate.now().toString())
                                    else -> {
                                        val id = text.removePrefix("/route ").trim().toLongOrNull()
                                        val nav = chat.navPaths
                                        val path =
                                            if (id != null && nav != null && chat.turnPrefix().isBlank()) {
                                                nav.list().singleOrNull {
                                                    it.id == id && it.state == dev.clavent.navpaths.RouteState.ACTIVE &&
                                                        it.steps.all {
                                                                step ->
                                                            step.kind == dev.clavent.navpaths.StepKind.LAUNCH || (step.kind == dev.clavent.navpaths.StepKind.TAP && step.beforeScreen != null)
                                                        }
                                                }
                                            } else {
                                                null
                                            }
                                        val result = if (path != null && turnGate.isCurrent(myTurn)) nav?.replay(path) else null
                                        if (result != null) {
                                            context.getString(R.string.local_route, result.done, result.total, result.stop.name)
                                        } else {
                                            context.getString(if (id == null) R.string.local_unsupported else R.string.local_missing)
                                        }
                                    }
                                }
                            }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            context.getString(R.string.local_missing)
                        }
                    if (turnGate.isCurrent(myTurn)) {
                        add(ChatItem.Assistant(key(), reply))
                        chat.repliesOut.tryEmit(reply)
                        chat.endsOut.tryEmit(TurnEnd.ANSWERED)
                        speakNext = false
                        turnTrace.finish()
                        endTurnBusy(myTurn)
                    }
                    return@withLock
                }
                // D.13: this chat's own route (or the default); an image turn uses the Görme role (3b-2).
                val shows = images.isNotEmpty() || attachments.any { SentKind.ofName(it).let { k -> k == SentKind.VIDEO || k == SentKind.PDF } }
                val eff = route().withVisionRoute(shows, chat.visionRoute()) { chat.routeUsable(it) }
                if (eff.fellBack) {
                    add(ChatItem.Notice(key(), context.getString(R.string.chat_route_fell_back)))
                    setRoute(null)
                }
                val choice =
                    if (shows || chat.quick || text.startsWith("/")) {
                        null
                    } else {
                        chat.advise(text, eff.route, routeState.value != null, holdsPrivate())
                    }
                val proposed = choice?.route ?: eff.route
                val (picked, block) =
                    backupGate.withBackup(
                        if (chat.quick) chat.quickRoute(eff.route) else proposed,
                        runCatching { chat.credentialCheck(proposed) }.getOrNull(),
                    )
                if (!turnGate.isCurrent(myTurn)) return@withLock // stopped while being checked: nothing is sent
                if (block != null) {
                    add(ChatItem.Notice(key(), context.getString(block), isError = true))
                    turnTrace.finish(isError = true)
                    endTurnBusy(myTurn)
                } else {
                    estimate = null
                    val worthSaying = choice != null && (choice.reason != "default" || choice.estimate != null)
                    if (choice != null && worthSaying && choice.route == picked) {
                        val reason =
                            when (choice.reason) {
                                "fixed" -> R.string.route_pinned
                                "private" -> R.string.route_private
                                "economy" -> R.string.route_economy
                                "complex" -> R.string.route_complex
                                else -> R.string.route_normal
                            }
                        val price = choice.estimate?.usd() ?: context.getString(R.string.route_no_price)
                        estimate = choice.estimate?.usd()
                        add(ChatItem.Notice(key(), context.getString(R.string.route_estimate, picked.model, context.getString(reason), price)))
                    }
                    // Said by the app itself: the model still gets the words, and a file is never dropped in silence.
                    if (shows && chat.sees(picked) == false) add(ChatItem.Notice(key(), context.getString(R.string.chat_model_blind, picked.model)))
                    // A new turn: this chat's earlier cards/calls are no longer its request.
                    chat.chatTurns.begin(turnOwner())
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
        val e = chat.dshEngine ?: return
        scope.launch { runCatching { e.client() }.onFailure { DiagLog.error(ChatSession.TAG, "dsh prewarm", it) } }
    }

    /** Orders the credential check and the send of new dsh turns. */
    private val dshGate = Mutex()

    /** This chat on the embedded dsh engine; made on first use (its event subscription starts then). */
    @Volatile internal var dsh: ChatDshRun? = null

    /** dsh tool call id -> item key, touched only by the dsh event collector. */
    private val dshToolKeys = HashMap<String, String>()

    private fun dshRun(): ChatDshRun =
        synchronized(this) {
            dsh ?: ChatDshRun(
                checkNotNull(chat.dshEngine),
                scope,
                sessionId,
                object : ChatDshRun.Sink {
                    override fun event(e: StreamEvent) = onStreamEvent(e, dshToolKeys)

                    override fun notice(
                        res: Int,
                        isError: Boolean,
                    ) = add(ChatItem.Notice(key(), context.getString(res), isError))

                    override fun failed(e: Throwable) {
                        DiagLog.error(ChatSession.TAG, "dsh send failed", e)
                        add(ChatItem.Notice(key(), context.getString(R.string.chat_dsh_start_failed, e.message.orEmpty()), isError = true))
                        chat.onTurnOutcome(outcome(stopped = false, isError = true, error = e.message))
                        turnTrace.finish(isError = true)
                        finishTurnFromEvent()
                    }

                    override fun interrupted() = parkedTurn.park(sessionId)

                    override fun continuePrompt(): String {
                        val checkpoint = turnCheckpoint(itemList.value)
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
                        to: DshRoute,
                        reason: FailoverReason,
                        error: String?,
                    ) = backupGate.onFallback(to, reason, error)
                },
                history = chat.dshHistory,
                onChatOnlyOverridden = { chat.decisions?.stats?.recordChatOnlyOverridden() },
                network = AndroidNetworkProbe(context),
            ).also {
                it.inFlight = chat.turnInFlight
                it.failoverSource =
                    BackupFailoverSource(
                        chat.backupRoutes,
                        chat.routeUsable,
                        chat.credentialCheck,
                        chat.onFailover,
                        privateData = ::holdsPrivate,
                        onKept = { notice(context.getString(R.string.backup_kept_private), isError = false) },
                    )
                dsh = it
            }
        }

    /** Health or money records were read in this chat. */
    private fun holdsPrivate() = itemList.value.any { row -> row is ChatItem.Tool && PrivateRecords.isPrivate(row.name) }

    /** The decision model judging this chat's turns (D4): chat-only holds and route replays. */
    private val turnJudge =
        ChatTurnJudge(
            scope,
            object : ChatTurnJudge.Sink {
                override fun decisions(): DecisionHub? = chat.decisions

                override fun navPaths(): NavPaths? = chat.navPaths

                override fun dshRun(): ChatDshRun = this@ChatRun.dshRun()

                override fun trySend(block: () -> Unit) = this@ChatRun.trySend(block)

                override fun sendToRun(
                    run: ChatDshRun,
                    message: String,
                    images: List<Pair<String, String>>,
                    chatOnly: Boolean,
                    route: DshRoute?,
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
        route: DshRoute? = null,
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
    @Volatile internal var hadActivity = false

    /** The wrap-up turn itself is in flight; its own stop must not wrap up again (M-10). */
    @Volatile internal var wrappingUp = false

    /** The reply being streamed: its item key and the text so far. Touched only by the dsh event collector. */
    internal var liveKey: String? = null
    internal val liveText = StringBuilder()
    internal var livePublishedAt = 0L

    /** The last finished assistant text of the turn; a dsh Done carries no reply text. */
    @Volatile internal var lastReplyText: String? = null

    /**
     * Gece tasarımı A: takes back the waiting message [key]; [restore] gets its text for the composer. A message the
     * engine already took stays (it is no longer waiting). [stop] below interrupts the turn instead.
     */
    fun unqueue(
        key: String,
        restore: (String) -> Unit,
    ) {
        val item = itemList.value.firstOrNull { it is ChatItem.User && it.key == key } as? ChatItem.User ?: return
        val id = item.messageId ?: return
        if (!item.queued) return
        val run = dsh ?: return
        scope.launch {
            if (run.unqueue(id)) {
                itemList.update { removeUser(it, key) }
                restore(item.text)
            } else {
                itemList.update { markDelivered(it, id) }
            }
        }
    }

    fun stop() {
        // G1/D1: stopping is scoped to the current turn; a second stop is a no-op.
        val stoppedTurn = turnGate.stopCurrent() ?: return
        chat.chatTurns.end(turnOwner())
        val judging = turnJudge.isJudging()
        turnJudge.cancelJudge()
        if (dsh?.busy != true && judging) {
            // Stopped while the decision model was still judging the message: it is never sent.
            endRoute(false)
            endTurnBusy(stoppedTurn)
            chat.endsOut.tryEmit(TurnEnd.STOPPED)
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
        chat.endsOut.tryEmit(TurnEnd.STOPPED)
        add(ChatItem.Notice(key(), context.getString(R.string.chat_stopped)))
    }

    /** Ends the chat's background jobs, then the turn under way. A turn the user starts meanwhile is left alone. */
    fun stopWithJobs() {
        val busyNow = _busy.value
        val jobs = runningJobs(itemList.value).map { it.id }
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
        if (_busy.value) chat.chatTurns.end(turnOwner())
        // A chat closed mid-turn on dsh: only stopping the engine ends its run.
        dsh?.takeIf { it.busy }?.stop()
        if (_busy.value) turnTrace.finish(stopped = true)
        turnGate.close().also { releaseTurnResources() }
        _busy.value = false
    }

    fun loadTranscript(id: String) {
        val (page, built) = history.loadPage(id, null, ChatSession.INITIAL_EVENTS).let { it to mutableListOf<ChatItem>() }
        val toolKeys = HashMap<String, String>()
        page.first.forEach { e ->
            when (e) {
                is StreamEvent.UserText ->
                    built.addUser(ChatItem.User(key(), ContentRedaction.text(e.text), messageId = e.id))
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
                            val redacted = clipToolResult(ContentRedaction.text(e.text), 4000)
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
                is StreamEvent.PlanMode -> planModeOn.value = e.active
                else -> Unit
            }
        }
        itemList.update { live -> evictImagesOverBudget((markInterimReplies(built) + live).takeLast(ChatSession.WINDOW_CAP)) }
        _olderCursor.value = page.second
        applyEdit().also { if (built.any { it is ChatItem.Job }) refreshJobs() }
        restoreInterrupted(id)
        if (parkedTurn.turn.value != null) stepState.value = interruptedSteps(page.first)
    }

    /** Item 28: re-parks this chat's turn when it was in flight as the app process died. */
    private var resumeRead = false

    private fun restoreInterrupted(id: String) {
        parkedTurn.restore(id)
        if (resumeRead) {
            resumeRead = false
            parkedTurn.continueInterrupted()
        }
    }

    /** Marks the message this branch was opened with as edited ("Düzenlendi"), if it was. */
    fun applyEdit() {
        val edit = chat.editOf(sessionId) ?: return
        itemList.update { EditMarks.apply(it, edit) }
    }

    /** The engine jobs of this chat (E13): output, stopping one, and the job-list reconciliation. */
    private val chatJobs =
        ChatJobs(
            scope,
            object : ChatJobs.Sink {
                override fun sessionId(): String? = sessionId

                override fun engine(): DshEngine? = chat.dshEngine

                override fun text(res: Int): String = context.getString(res)

                override fun notice(
                    text: String,
                    isError: Boolean,
                ) = this@ChatRun.notice(text, isError)

                override fun updateItems(transform: (List<ChatItem>) -> List<ChatItem>) {
                    itemList.update(transform)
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

    internal fun setAssistant(
        k: String,
        text: String,
    ) = itemList.update { list ->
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

    /** Ends route recording for this turn; the window closes at once, the save runs in the background. */
    internal fun endRoute(success: Boolean) {
        val nav = chat.navPaths ?: return
        scope.launch(start = CoroutineStart.UNDISPATCHED) { nav.endTurn(success) }
    }

    /** P0-05: this chat's turn parked after an engine loss; Continue / Send again resume it. */
    internal val parkedTurn =
        ChatParkedTurn(
            object : ChatParkedTurn.Sink {
                override fun restoreParkedTurn(): Boolean {
                    val id = sessionId ?: return false
                    val message = chat.turnInFlight.find(id)?.takeIf { it.deferredUntil <= System.currentTimeMillis() }?.userMessageId
                    val selected = route()
                    val mode =
                        if (message != null && !selected.fellBack && chat.currentRun.value === this@ChatRun) {
                            ReadRecovery(context.filesDir).take(id, message, selected.route)
                        } else {
                            null
                        }
                    val ok = dshRun().restoreParkedTurn(mode, selected.route.takeIf { mode != null })
                    resumeRead = ok && mode != null
                    return ok
                }

                override fun addInterruptedNotice() {
                    if (resumeRead) return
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
                    chat.onTurnOutcome(outcome(stopped = false, isError = true, error = null))
                    finishTurnFromEvent()
                    chat.endsOut.tryEmit(TurnEnd.FAILED)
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
                    taskSinceAt.value = if (stepState.value == null) 0L else turnStartedAt
                }

                override fun startResumedTurn() {
                    val text = itemList.value.filterIsInstance<ChatItem.User>().lastOrNull()?.text.orEmpty()
                    turnTrace.open(displayPrompt(text).ifBlank { context.getString(R.string.trace_untitled) })
                    chat.chatTurns.begin(turnOwner())
                    subagentWatcher.watch()
                }

                override fun endTurnBusy(myTurn: Long) = this@ChatRun.endTurnBusy(myTurn)
            },
            chat.turnInFlight,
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
        route: DshRoute?,
    ) = trySend {
        run.send(message, images, if (chatOnly) chatOnlyMode() else null, route)
    }

    /** Ends the current turn after a send-path failure; a no-op when no turn is outstanding. */
    private fun failTurn(e: Throwable) {
        val finished = finishTurnFromEvent() ?: return
        DiagLog.error(ChatSession.TAG, "dsh send failed", e)
        val text = context.getString(R.string.chat_dsh_start_failed, e.message.orEmpty())
        add(ChatItem.Notice(key(), text, isError = true))
        chat.endsOut.tryEmit(if (finished.second) TurnEnd.STOPPED else TurnEnd.FAILED)
        chat.onTurnOutcome(outcome(finished.second, isError = true, error = e.message))
        turnTrace.finish(isError = true)
    }

    internal fun add(item: ChatItem) = itemList.update { evictImagesOverBudget((it + item).takeLast(ChatSession.WINDOW_CAP)) }

    /** A notice in this chat from outside a turn (D.13: a branch that could not be made; UX bulguları 4/5). */
    fun notice(
        text: String,
        isError: Boolean,
        action: NoticeAction? = null,
        actionArg: String? = null,
    ) = add(ChatItem.Notice(key(), text, isError, action, actionArg))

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
                val page = history.loadPage(id, cursor, ChatSession.OLDER_PAGE_EVENTS)
                if (page.first.isNotEmpty()) {
                    val older = buildChatItems(page.first, ::key)
                    itemList.update { live ->
                        evictImagesOverBudget((markInterimReplies(older + live)).takeLast(ChatSession.WINDOW_CAP))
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
        TurnResources.shared.releaseTurn(turnOwner())
    }

    /** The credential gate and mid-turn failover notes of this chat's turns (3b-1). */
    private val backupGate =
        ChatBackupGate(
            { mayReadOn(route().route, chat.backupRoutes(), holdsPrivate()) },
            chat.routeUsable,
            chat.credentialCheck,
            object : ChatBackupGate.Sink {
                override fun text(
                    res: Int,
                    vararg args: Any,
                ): String = context.getString(res, *args)

                override fun notice(line: String) = add(ChatItem.Notice(key(), line))

                override fun recordOutcome(outcome: TurnOutcome?) = chat.onTurnOutcome(outcome)

                override fun recordFailedAttempt(error: String?) {
                    chat.onTurnOutcome(outcome(stopped = false, isError = true, error = error))
                }

                override fun switchTurnRoute(route: DshRoute) {
                    turnRoute = route
                }

                override fun recordGateSwitch(
                    from: DshRoute,
                    to: DshRoute,
                ) = chat.recordGateFailover(from, to)
            },
        )

    /** Post-turn learning of this chat (öğrenen hafıza): extraction and suggestion resolving. */
    internal val learning =
        ChatLearning(
            scope,
            { chat.memoryAuto },
            object : ChatLearning.Sink {
                override fun sourceSession(): String? = sessionId

                override fun lastUserText(): String? = lastUserText(itemList.value)

                override fun showSuggestion(candidate: MemoryCandidate) {
                    add(
                        ChatItem.Notice(
                            key(),
                            chat.learnedText(candidate),
                            actionArg = encodeSuggestionArg(candidate),
                        ),
                    )
                }

                override fun items(): List<ChatItem> = itemList.value

                override fun removeItem(itemKey: String) {
                    itemList.update { list -> list.filterNot { it.key == itemKey } }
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
                    chat.endsOut.tryEmit(TurnEnd.ANSWERED)
                    chat.repliesOut.tryEmit(text)
                }

                override fun shouldSpeak(): Boolean = speakNext && chat.speakEnabled()

                override fun speakReply(text: String) = chat.speak(text)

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
            { chat.offlineFallback },
        )
}
