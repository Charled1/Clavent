package dev.clavent.chat

import androidx.annotation.StringRes
import dev.clavent.R
import dev.clavent.diag.DiagLog
import dev.clavent.engine.DshClient
import dev.clavent.engine.DshEngine
import dev.clavent.engine.EngineStoppedException
import dev.clavent.engine.EngineUpdate
import dev.clavent.engine.JsonRpcException
import dev.clavent.engine.JsonRpcPeer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.UUID

/**
 * One chat on the embedded dsh engine (the [ChatSession] dsh branch). Pure: no Android types, so it runs against a
 * scripted engine in tests.
 *
 * - The engine's events reach [Sink.event] as [StreamEvent]s ([DshEventMapper]); the subscription to [DshEngine.updates]
 *   starts in the constructor, before anything is sent. Only events of the generation this session is open on count.
 * - A message sent while a turn runs is steered into it (`mode: steer`).
 * - A chat-only turn holds its text back while it could still be the needs-tools marker: plain text flushes at
 *   once, and a marker reply re-runs the same message once with the full tools, the marker never shown.
 * - dsh has no per-session cancel: [stop] cancels this chat's pending deliveries (a cold start included), stops the
 *   engine and ends the turn with a synthesized Done (the engine never sends one for a stopped run). The next message
 *   starts a new engine and `session/resume`s first, then reports Init itself (the mapper only emits Init on a
 *   session's first turn).
 * - The engine stopped on purpose by another chat (or the idle shutdown) under a running turn: the turn is
 *   parked ([parkTurn]) with an [R.string.engine_stopped_by_other] notice — kept apart from the other chat,
 *   nothing is re-sent until the user continues or sends again.
 * - Engine crash under a running turn: [R.string.engine_restarting] notice, a new engine, `session/resume`, and
 *   the kept turn continues there. "Logged" = a `user/message` whose `data.id` is the `messageId`
 *   `session/prompt` returned (dsh-sdk-jsonrpc-server `prompt` returns the id of the very message it hands to
 *   `followup`/`steer`, so the ids match for follow-up turns and steers alike). Messages the dead engine had not
 *   logged yet are sent again unchanged; a turn whose own message was already logged continues with
 *   [Sink.continuePrompt] instead — the original prompt is never re-sent, so no tool call replays. One automatic
 *   recovery per turn; a second crash (or a failed reconnect) parks the turn for Continue / Send again.
 * - Silence watchdog (P0-06): until the first model output the no-reply timer above applies; afterwards a turn
 *   with no activity for [silenceMs] parks ([silenceTimeout]) instead of hanging busy forever. Activity is any
 *   non-bookkeeping engine event, plus the `step/start`/`step/end` heartbeats; bookkeeping never counts. The
 *   timer pauses while a tool call is open (`tool/call` without its `tool/result` — a running tool, an approval
 *   inside it, or an ask-user question are legitimate waits) or an approval card waits (`approval/asked`
 *   without `approval/decided`); the closing event re-arms it. dsh has no per-session cancel, so firing stops
 *   the shared engine like [noReply]; other chats park their turns (above) rather than lose them.
 * - App death mid-turn (item 28): while a turn runs, a [TurnInFlightStore] record is on disk (cleared at Done,
 *   park and stop). A leftover record on the next open restores the parked state ([restoreParkedTurn]) instead
 *   of the turn vanishing: Continue / Send again resume the session, the prompt is never replayed.
 * - Backup model chain (ROADMAP 3b-1): a retryable model-side failure re-runs the turn on the next backup route
 *   from [failoverSource] ([Sink.fallback] reports it) — never after a tool call ran in the turn.
 * - Offline (2.0 item 23): before a turn is dispatched the network probe must report a validated
 *   internet connection; offline, the turn parks at once with [R.string.chat_no_network] (message kept,
 *   nothing sent) instead of sitting "working" until the no-reply watchdog. A mid-turn drop parks the
 *   turn the same way after a short grace (a tool/approval pause defers it to the pause's end), so the
 *   turn surfaces in seconds; the watchdogs above are unchanged.
 */
class ChatDshRun(
    private val engine: DshEngine,
    private val scope: CoroutineScope,
    initialSession: String?,
    private val sink: Sink,
    private val newSessionId: () -> String = { UUID.randomUUID().toString() },
    /** Every event of this chat is logged here (drawer, transcript); a deleted id is never resumed or prompted. */
    private val history: DshHistory? = null,
    /** How long a prompted turn may stay without any model output before it ends as "no reply" (OpenCode audit P0.5). */
    private val noReplyMs: Long = NO_REPLY_MS,
    /** Called once when a chat-only turn asks for its tools back with the marker and the message re-runs. */
    private val onChatOnlyOverridden: () -> Unit = {},
    /** P0-06: silence after first output before parking (pauses while a tool runs or approval waits). */
    private val silenceMs: Long = SILENCE_MS,
    /** Connectivity probe for the offline precheck and the mid-turn drop watch (2.0 item 23). */
    private val network: NetworkProbe = AlwaysOnlineNetworkProbe,
    /** How long the network must stay down mid-turn before the turn parks as offline. */
    private val offlineGraceMs: Long = OFFLINE_GRACE_MS,
) {
    interface Sink {
        fun event(e: StreamEvent)

        fun notice(
            @StringRes res: Int,
            isError: Boolean,
        )

        /** Sending failed; the turn it would have started is over. */
        fun failed(e: Throwable)

        /** The turn was parked after an engine loss (P0-05): kept pending, awaiting Continue / Send again. */
        fun interrupted() {}

        /**
         * The prompt that continues a logged-but-unfinished turn on a resumed session (never a replay of the
         * user's own message); "" when this sink cannot continue one.
         */
        fun continuePrompt(): String = ""

        /**
         * The turn is being re-run on backup route [to] after [reason]; [error] is the failed attempt's raw provider
         * text (never a key). The sink records the failed attempt's outcome and shows the switch note.
         */
        fun fallback(
            to: dev.clavent.engine.DshRoute,
            reason: dev.clavent.engine.FailoverReason,
            error: String?,
        ) {}
    }

    /** The user changed this chat's model during a turn (D.13): the engine uses it from the turn's next step. */
    suspend fun applyRoute(route: dev.clavent.engine.DshRoute) {
        val client = onClient ?: return
        val sid = sessionId ?: return
        client.setSessionModel(sid, route)
    }

    @Volatile var sessionId: String? = initialSession
        private set

    /**
     * The one lock of the turn state machine: busy, parked and recovered flags and the pending/turn lists
     * change only inside it, so a send, a park and a turn end can never interleave half-way. Sink
     * callbacks and deliveries always run after it is released.
     */
    private val stateLock = Any()

    private var busyState = false

    /** A turn is running (from the message that starts it to its Done, real or synthesized). */
    val busy: Boolean get() = synchronized(stateLock) { busyState }

    /** When the running turn started (the in-flight record's start time, item 28). */
    @Volatile private var turnStartedAtMillis = 0L

    /**
     * The durable turn-in-flight record (app-death recovery, item 28); wired by [ChatSession] right after
     * construction. Null disables it (most tests).
     */
    @Volatile internal var inFlight: TurnInFlightStore? = null

    /** The session may exist in the engine's store (a known id): a new engine generation must resume it first. */
    @Volatile private var stored = initialSession != null

    /** The generation this session is open on; events of any other generation are ignored. */
    @Volatile private var openedOn: DshClient? = null

    /** The generation this chat last delivered on; a Closed of any other generation is not about this chat. */
    @Volatile private var onClient: DshClient? = null

    /** Guarded by [stateLock]. */
    private var recoveredState = false

    /** An engine loss parked the turn (P0-05): its messages are kept until Continue / Send again or a new send. */
    private var parkedState = false

    /**
     * Guarded by [stateLock]. Bumped whenever a message is sent, a parked turn resumes, the chat-only marker
     * re-runs or a turn segment ends, so a park attempt captured for an older turn can never park the turn
     * that superseded it (see [onClosed]).
     */
    private var epochState = 0L

    /**
     * Runs from the prompt of a turn to its first model output; firing ends the turn ([noReply]). Once output
     * was produced the same job runs the P0-06 silence timer instead ([armSilence], [silenceTimeout]).
     */
    @Volatile private var watchdog: Job? = null

    /** 2.0 item 23: grace timer after a mid-turn network drop; fires only if still offline. */
    @Volatile private var offlineJob: Job? = null

    /** The held chat-only reply (see [ChatOnlyHold]); held events reach the chat through the sink. */
    private val chatOnlyHold = ChatOnlyHold { sink.event(it) }

    /** The turn activity bookkeeping (see [TurnActivityTracker]): output, pauses, and the offline deferral. */
    private val activity =
        TurnActivityTracker(
            cancelWatchdog = { watchdog?.cancel() },
            armSilenceTimer = { armSilence() },
            onOutput = { failoverRunner.note(TurnFact.OUTPUT) },
        )

    /**
     * The backup model chain (ROADMAP 3b-1), wired by [ChatSession] like [inFlight]; null disables failover, so the
     * turn ends exactly as it did before the chain existed. The runner owns the failover facts and tried routes.
     */
    @Volatile internal var failoverSource: BackupFailoverSource? = null

    private val failoverRunner =
        BackupFailoverRunner(
            scope,
            track = { job ->
                synchronized(jobs) { jobs += job }
                job.invokeOnCompletion { synchronized(jobs) { jobs -= job } }
            },
            starterOf = { failoverStarter() },
            sinkFallback = { to, reason, error -> sink.fallback(to, reason, error) },
            rerun = { starter, candidate -> rerunOnBackup(starter, candidate) },
        )

    /** Messages the engine has not logged yet; guarded by [stateLock]. */
    private val pending = mutableListOf<Outgoing>()

    /** `user/message` ids seen before their prompt answer arrived; guarded by [stateLock]. */
    private val claimed = HashSet<String>()

    /**
     * Messages that started the current turn; guarded by [stateLock]. Leftover pending at Done runs as
     * the next turn.
     */
    private var turnBaseline: Set<Outgoing> = emptySet()

    /** Every message of the turn in progress (starter and steers), logged or not; guarded by [stateLock]. */
    private val turnMessages = mutableListOf<Outgoing>()

    /** Deliveries in flight (start, resume, prompt); [stop] cancels them. Guarded by itself. */
    private val jobs = HashSet<Job>()

    /** One open/prompt sequence at a time (a resume must precede the prompts of its generation). */
    private val delivery = Mutex()

    private val collector: Job =
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            engine.updates.collect { u ->
                // G1/D5: one bad event (or a throwing sink) must not kill collection for
                // good — the turn would stay busy forever with its reply invisible.
                try {
                    when (u) {
                        is EngineUpdate.Event -> if (u.client === openedOn) onEvent(u.sessionId, u.event, u.client)
                        is EngineUpdate.Closed -> onClosed(u)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    DiagLog.error("ChatDshRun", "dsh event handling failed: ${e.javaClass.simpleName}")
                }
            }
        }

    /** 2.0 item 23: watches the network for the whole chat; a mid-turn drop parks quickly (below). */
    private val networkCollector: Job =
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            network.online.collect { online -> onNetworkChange(online) }
        }

    /** Messages not logged by the engine yet (tests). */
    internal fun pendingCount() = synchronized(stateLock) { pending.size }

    /** The turn is parked after an engine loss, awaiting Continue / Send again (tests, [ChatSession]). */
    internal fun isParked() = synchronized(stateLock) { parkedState }

    /** Records the running turn on disk, so dying with it leaves a trace (item 28); never the message text. */
    private fun markInFlight(userMessageId: String?) {
        val sid = sessionId ?: return
        inFlight?.mark(sid, userMessageId, turnStartedAtMillis.takeIf { it > 0 } ?: System.currentTimeMillis())
    }

    /** The turn is over (or parked, which already offers its actions in memory): the record has done its job. */
    private fun clearInFlight() {
        sessionId?.let { inFlight?.clear(it) }
    }

    /**
     * App death mid-turn (item 28): a leftover in-flight record for this session means the process died while
     * the turn ran. Seed the parked state — no message is invented or re-sent: the user message reached the
     * engine before the death in every case but the prompt-in-flight window, and [recoveryMessages] continues
     * a logged turn with [Sink.continuePrompt] instead of replaying its prompt.
     */
    internal fun restoreParkedTurn(): Boolean =
        synchronized(stateLock) {
            val sid = sessionId
            val restore =
                !busyState && !parkedState && sid != null && inFlight?.find(sid) != null &&
                    pending.isEmpty() && turnMessages.isEmpty()
            if (restore) {
                // Placeholder starter: only its existence (and mode/route) feeds recoveryMessages.
                turnMessages += Outgoing("", emptyList())
                parkedState = true
            }
            restore
        }

    fun send(
        text: String,
        images: List<Pair<String, String>>,
        mode: kotlinx.serialization.json.JsonObject? = null,
        /** The chat's model route for the turn this message starts (D.13); ignored for a steer. */
        route: dev.clavent.engine.DshRoute? = null,
    ) {
        val msg = Outgoing(text, images, mode, route)
        // One atomic transition: steer-or-new, the pending lists and the busy/parked flags move together,
        // so a park landing mid-send can neither be overwritten nor lose the kept messages.
        val (steer, deliverList) =
            synchronized(stateLock) {
                epochState++
                val wasSteer = busyState
                val wasParked = parkedState
                pending += msg
                if (!wasSteer) {
                    turnBaseline = pending.toSet()
                    turnMessages.clear()
                    turnMessages += pending
                    failoverRunner.resetTurn()
                } else {
                    turnMessages += msg
                }
                busyState = true
                parkedState = false
                if (!wasSteer) recoveredState = false
                // A send superseding a parked turn delivers the kept, still-unlogged messages first, in order.
                wasSteer to if (wasParked) pending.toList() else listOf(msg)
            }
        if (!steer) {
            turnStartedAtMillis = System.currentTimeMillis()
            markInFlight(null)
        }
        launchDelivery(deliverList, steer)
    }

    /** Continue after [parkTurn]: resumes the kept turn on a fresh engine (see [resumeParked]). */
    fun continueTurn(): Boolean = resumeParked()

    /** Send again after [parkTurn]: the same kept turn, delivered once (see [resumeParked]). */
    fun resendTurn(): Boolean = resumeParked()

    /**
     * Both parked-turn actions route here: messages the dead engine never logged are delivered unchanged, and a
     * turn whose own message was logged continues with [Sink.continuePrompt]. Neither can duplicate a logged
     * message or replay a tool call; each user-initiated resume gets a fresh single auto-retry budget.
     */
    private fun resumeParked(): Boolean {
        // Fetched before the lock: the sink is UI code and must never run while stateLock is held.
        val continueText = sink.continuePrompt()
        // The ready check, the recovery snapshot and the un-park are one transition: two resumes (or a
        // resume racing a send) can never both deliver the kept turn.
        val messages =
            synchronized(stateLock) {
                if (!parkedState || busyState) {
                    emptyList()
                } else {
                    val recoveredMessages = recoveryMessages(continueText)
                    if (recoveredMessages.isNotEmpty()) {
                        parkedState = false
                        recoveredState = false
                        busyState = true
                        epochState++
                    }
                    recoveredMessages
                }
            }
        val go = messages.isNotEmpty()
        if (go) {
            turnStartedAtMillis = System.currentTimeMillis()
            markInFlight(null)
            launchDelivery(messages, steer = false)
        }
        return go
    }

    /**
     * What a restarted (or resumed) engine gets for the kept turn: the messages it never logged, unchanged — or,
     * when the turn's own message was already logged, one continue prompt on the resumed session. Re-sending a
     * logged prompt would make the model redo the turn, tool calls included; continuing never replays a tool
     * call, and a call cut off mid-run is UNKNOWN to McpHandler's ledger, which asks before any exact repeat.
     * Callers hold [stateLock] across the snapshot and their claim, so this runs under it (reentrant);
     * they fetch [Sink.continuePrompt] before entering the lock and pass it in as [continueText], so sink
     * code never runs while the lock is held.
     */
    private fun recoveryMessages(continueText: String): List<Outgoing> {
        val unlogged = synchronized(stateLock) { pending.toList() }
        val starter = synchronized(stateLock) { turnMessages.firstOrNull() }
        val cont =
            if (unlogged.isEmpty() && starter != null && continueText.isNotBlank()) {
                Outgoing(continueText, emptyList(), starter.mode, starter.route).also {
                    synchronized(stateLock) {
                        pending += it
                        turnMessages += it
                        turnBaseline = turnBaseline + it
                    }
                }
            } else {
                null
            }
        if (unlogged.isNotEmpty()) unlogged.forEach { it.messageId = null }
        return unlogged.ifEmpty { listOfNotNull(cont) }
    }

    /**
     * Takes back a message still waiting for the running turn's next step (Gece tasarımı A). False when the engine
     * already took it (dsh session/queue-item-not-found) or there is no engine to ask.
     */
    suspend fun unqueue(messageId: String): Boolean {
        val sid = sessionId ?: return false
        val client = onClient ?: return false
        val removed = runCatching { client.removeQueued(sid, messageId) }.isSuccess
        if (removed) synchronized(stateLock) { pending.removeAll { it.messageId == messageId } }
        return removed
    }

    /** Stops the engine; a running turn ends here and nothing this chat queued is sent afterwards. */
    fun stop() {
        failoverRunner.note(TurnFact.USER_STOPPED)
        watchdog?.cancel()
        offlineJob?.cancel()
        offlineJob = null
        synchronized(jobs) { jobs.toList() }.forEach { it.cancel() }
        // Null the client before stopping the engine, so the resulting Closed is ignored here (onClosed
        // checks onClient) instead of racing this claim and parking the turn being stopped.
        openedOn = null
        onClient = null
        engine.stop()
        val wasBusy =
            synchronized(stateLock) {
                pending.clear()
                claimed.clear()
                turnMessages.clear()
                parkedState = false
                val running = busyState
                busyState = false
                running
            }
        chatOnlyHold.clear()
        resetActivity()
        clearInFlight()
        if (wasBusy) emitDone(isError = false)
    }

    /** The chat is closed: no more events for it. The engine keeps running for other chats. */
    fun close() {
        watchdog?.cancel()
        offlineJob?.cancel()
        offlineJob = null
        synchronized(jobs) { jobs.toList() }.forEach { it.cancel() }
        collector.cancel()
        networkCollector.cancel()
        resetActivity()
        synchronized(stateLock) { parkedState = false }
    }

    /** P0-06: clears the silence-watchdog activity state (new turn, turn over, chat gone). */
    private fun resetActivity() = activity.reset()

    /** P0-06: a tool call is running or an approval waits for the user — legitimate waits, never silence. */
    private fun paused() = activity.paused()

    private fun launchDelivery(
        messages: List<Outgoing>,
        steer: Boolean,
    ) {
        val job = scope.launch(start = CoroutineStart.LAZY) { deliver(messages, steer) }
        synchronized(jobs) { jobs += job }
        job.invokeOnCompletion { synchronized(jobs) { jobs -= job } }
        job.start()
    }

    private suspend fun deliver(
        messages: List<Outgoing>,
        steer: Boolean,
    ) {
        // Set once this delivery holds a client: only then does a Closed update for it end the turn (onClosed).
        var holding = false
        try {
            if (!steer && !network.isOnline()) {
                // Offline precheck (2.0 item 23): the model provider is unreachable, so dispatching would
                // only sit "working" until the no-reply watchdog. Park the turn instead: the message stays
                // pending and Continue / Send again lands here again and re-checks before delivering.
                parkTurnCurrent(R.string.chat_no_network, isError = true)
                return
            }
            delivery.withLock {
                val client =
                    try {
                        engine.client()
                    } catch (e: EngineStoppedException) {
                        // Another chat stopped the engine while it was starting for us (our own stop cancels this
                        // job instead): park the turn instead of dropping it (P0-05).
                        if (currentCoroutineContext().isActive) parkTurnCurrent(R.string.engine_stopped_by_other, false)
                        return
                    }
                onClient = client
                holding = true
                val sid = sessionId ?: newSessionId().also { sessionId = it }
                if (history?.isDeleted(sid) == true) {
                    // The chat was deleted while this was queued: it must not be resumed, nor its text re-sent.
                    synchronized(stateLock) {
                        pending.removeAll(messages)
                        turnMessages.removeAll(messages)
                        parkedState = false
                        if (!steer) busyState = false
                    }
                    return
                }
                open(client, sid)
                // Item 28: from here the session id is known even for a brand-new chat: leave the record before
                // the prompt goes out, then fill in the id the engine answers with.
                if (!steer) markInFlight(messages.firstOrNull()?.messageId)
                // Before the prompt: its first output may arrive ahead of its answer, and must find this timer to replace.
                if (!steer) armWatchdog()
                messages.forEachIndexed { i, msg ->
                    if (i == 0 && !steer) chatOnlyHold.arm(msg.mode, ChatOnlyStarter(msg.text, msg.images, msg.route))
                    val id = client.prompt(sid, msg.text, attachments(msg.images), steer || i > 0, msg.mode, msg.route)
                    stored = true
                    msg.messageId = id
                    if (!steer && i == 0) markInFlight(id.takeIf { it.isNotEmpty() })
                    val logged = synchronized(stateLock) { claimed.remove(id).also { if (it) pending.remove(msg) } }
                    // D.13: the chat's user row learns its engine id, so it can be edited or retried as a branch.
                    // A marker-escape re-run is the same user message: it earns no second user row.
                    if (id.isNotEmpty() && !msg.rerun) sink.event(StreamEvent.UserMessageId(id))
                    if (logged) sink.event(StreamEvent.UserDelivered(id))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The channel closed under us: the Closed update (engine death or a stop) takes it from here. An engine
            // that died while starting gave us no client, so no Closed update is ours: park the turn (P0-05)
            // instead of dropping the messages — Continue / Send again can deliver them once it starts again.
            if (e is JsonRpcException && e.code == JsonRpcPeer.CLOSED && holding) return
            DiagLog.error("ChatDshRun", "dsh delivery failed: ${e.javaClass.simpleName}")
            parkTurnCurrent(R.string.engine_turn_interrupted, true)
        }
    }

    private suspend fun open(
        client: DshClient,
        sid: String,
    ) {
        if (openedOn === client) return
        if (stored) {
            try {
                client.resume(sid)
            } catch (e: JsonRpcException) {
                // A session the engine never stored: the prompt creates it. A closed channel is not that.
                if (e.code == JsonRpcPeer.CLOSED) throw e
            }
            sink.event(StreamEvent.Init(sid))
        }
        openedOn = client
    }

    private fun onEvent(
        sid: String,
        event: JsonObject,
        client: DshClient,
    ) {
        val own = sessionId ?: return
        if (sid != own) return
        history?.append(sid, event, client)
        val type = (event["type"] as? JsonPrimitive)?.contentOrNull
        activity.onActivity(type, event)
        if (type == "user/message") {
            val id = ((event["data"] as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull
            if (id != null) {
                val known =
                    synchronized(stateLock) {
                        val hit = pending.firstOrNull { it.messageId == id }
                        if (hit != null) pending.remove(hit) else claimed += id
                        hit != null
                    }
                if (known) sink.event(StreamEvent.UserDelivered(id))
            }
        }
        DshEventMapper.map(sid, event).forEach { e -> dispatch(e) }
    }

    /**
     * Routes one mapped event. A chat-only turn's text is held back while it could still be the needs-tools marker:
     * diverging text flushes at once, a marker at Done re-runs the starter once with full tools (its Done
     * swallowed), anything else reaches the chat as it arrives.
     */
    private fun dispatch(e: StreamEvent) {
        noteEventFacts(e)
        val swallowed =
            when {
                e is StreamEvent.Done && chatOnlyHold.escapeReady() -> {
                    escapeChatOnly()
                    true
                }
                // Backup chain (3b-1): a retryable model-side Done starts the chain instead of reaching the chat.
                e is StreamEvent.Done && failoverDone(e) -> true
                chatOnlyHold.isArmed() && (e is StreamEvent.Text || e is StreamEvent.Reasoning) -> {
                    chatOnlyHold.hold(e)
                    true
                }
                else -> false
            }
        if (swallowed) return
        if (e is StreamEvent.Done) chatOnlyHold.flush()
        if (e is StreamEvent.Done) finishSegment()
        sink.event(e)
    }

    /** The failover facts of the turn so far: a tool call started, a tool call failed (3b-1). */
    private fun noteEventFacts(e: StreamEvent) {
        if (e is StreamEvent.ToolUse) failoverRunner.note(TurnFact.TOOL_USE)
        if (e is StreamEvent.ToolResult && e.isError) failoverRunner.note(TurnFact.TOOL_ERROR)
    }

    /** 3b-1: whether this Done is swallowed for a backup attempt; an exhausted chain replays it as before. */
    private fun failoverDone(e: StreamEvent.Done): Boolean {
        val reason =
            if (e.isError && e.failure == null) {
                failoverReasonFor(ProviderError.classify(e.text))
            } else {
                null
            }
        return reason != null &&
            startFailover(reason, e.text) {
                chatOnlyHold.flush()
                finishSegment()
                sink.event(e)
            }
    }

    /**
     * The turn segment ended: what it ran is logged; an answered prompt left over runs as dsh's next turn.
     * G1/D5: busy stays true while such a leftover (or an unanswered queued message) is still pending, so
     * Stop can still stop that next turn.
     */
    private fun finishSegment() {
        val more =
            synchronized(stateLock) {
                pending.removeAll { it in turnBaseline }
                claimed.clear()
                turnBaseline = pending.toSet()
                val leftover = pending.isNotEmpty()
                // This segment is over: a stale park captured for it must not park what follows, and a
                // turn that finished normally is never left parked (Continue would resurrect nothing).
                epochState++
                if (!leftover) {
                    turnMessages.clear()
                    parkedState = false
                }
                busyState = leftover
                leftover
            }
        if (!more) clearInFlight()
        // A leftover queued prompt runs as the next turn segment: it gets a fresh no-reply timer.
        if (more) armWatchdog()
    }

    /**
     * The marker escape: count it, drop the held reply unseen, and run the starter once more with the full tools
     * (no mode). The first turn's Done is swallowed by the caller, so the chat still shows one user message.
     */
    private fun escapeChatOnly() {
        val starter = chatOnlyHold.take() ?: return
        val rerun = Outgoing(starter.text, starter.images, null, starter.route, rerun = true)
        replaceTurn(rerun)
        onChatOnlyOverridden()
        launchDelivery(listOf(rerun), steer = false)
    }

    /** Makes [rerun] the turn in flight (marker escape, backup chain): the old segment's messages leave the lists. */
    private fun replaceTurn(rerun: Outgoing) {
        synchronized(stateLock) {
            pending.removeAll { it in turnBaseline }
            claimed.clear()
            pending += rerun
            turnBaseline = pending.toSet()
            turnMessages.clear()
            turnMessages += rerun
            busyState = true
            epochState++
        }
    }

    /** Backup chain (3b-1): the runner decides and attempts; this run only lends it the turn's starter. */
    private fun startFailover(
        reason: dev.clavent.engine.FailoverReason,
        error: String?,
        onExhausted: () -> Unit,
    ): Boolean = failoverSource?.let { failoverRunner.start(it, reason, error, onExhausted) } ?: false

    /** The prompt that started the turn in flight, in the runner's shape; null when no turn is running. */
    private fun failoverStarter(): FailoverStarter? =
        synchronized(stateLock) {
            turnMessages.firstOrNull()?.let { FailoverStarter(it.text, it.images, it.mode, it.route) }
        }

    /** The chain found a candidate: re-run the starter on it, like the marker escape (no second user row). */
    private fun rerunOnBackup(
        starter: FailoverStarter,
        candidate: dev.clavent.engine.DshRoute,
    ) {
        val rerun = Outgoing(starter.text, starter.images, starter.mode, candidate, rerun = true)
        replaceTurn(rerun)
        failoverRunner.resetAttempt()
        chatOnlyHold.clear()
        launchDelivery(listOf(rerun), steer = false)
    }

    private fun onClosed(u: EngineUpdate.Closed) {
        if (openedOn === u.client) openedOn = null
        if (onClient !== u.client) return
        onClient = null
        // Our own stop already ended the turn (busy is false); an idle chat has nothing to do.
        if (!busy) return
        if (u.intentional) {
            // Another chat stopped the shared engine (dsh cannot stop one session): keep this turn parked
            // apart from that chat instead of ending it; nothing is re-sent until the user acts.
            parkTurnCurrent(R.string.engine_stopped_by_other, false)
            return
        }
        // Fetched before the lock: the sink is UI code and must never run while stateLock is held.
        val continueText = sink.continuePrompt()
        // Claim the one automatic recovery atomically: the busy/recovered check, the recovery snapshot,
        // spending the retry and capturing this turn's epoch move together, so a racing send or a second
        // Closed cannot double it — and cannot be parked by this close's stale fall-through below.
        val (messages, epoch) =
            synchronized(stateLock) {
                val claimed =
                    if (!busyState || recoveredState) {
                        emptyList()
                    } else {
                        recoveryMessages(continueText).also { if (it.isNotEmpty()) recoveredState = true }
                    }
                claimed to epochState
            }
        if (messages.isNotEmpty()) {
            sink.notice(R.string.engine_restarting, false)
            launchDelivery(messages, steer = false)
        } else if (busy) {
            // Already recovered once, or nothing continuable: park the kept turn for Continue / Send again.
            // parkTurn re-checks the epoch under the lock: a turn that meanwhile ended, or a send that
            // superseded this one, is left alone instead of being parked by this stale close.
            parkTurn(R.string.engine_turn_interrupted, true, epoch)
        }
    }

    /** The current turn epoch (see [epochState]); other park callers pass this so they park the turn running now. */
    private fun currentEpoch(): Long = synchronized(stateLock) { epochState }

    /** Parks the turn running right now (offline precheck, network loss, silence watchdog, intentional stop). */
    private fun parkTurnCurrent(
        @StringRes res: Int,
        isError: Boolean,
    ) = parkTurn(res, isError, currentEpoch())

    /**
     * Keeps the pending turn after an engine loss (P0-05): no Done is synthesized and nothing is dropped — the
     * partial reply already shown stays in the chat, and [Sink.interrupted] offers Continue / Send again.
     * Parks only when [expectedEpoch] is still the current epoch: a caller that captured its epoch under
     * [stateLock] earlier (onClosed) thereby leaves a turn that has since ended or been superseded alone.
     */
    private fun parkTurn(
        @StringRes res: Int,
        isError: Boolean,
        expectedEpoch: Long,
    ) {
        // Flip busy->parked in one transition, before any callback: a send racing the notices below
        // already sees the parked turn and supersedes it (kept messages first) instead of being
        // overwritten back to parked — or losing the kept messages — when the callbacks return.
        val parkedNow =
            synchronized(stateLock) {
                if (!busyState || epochState != expectedEpoch) {
                    false
                } else {
                    busyState = false
                    parkedState = true
                    true
                }
            }
        if (!parkedNow) return
        offlineJob?.cancel()
        offlineJob = null
        activity.offlinePending = false
        watchdog?.cancel()
        chatOnlyHold.clear()
        clearInFlight()
        sink.notice(res, isError)
        sink.interrupted()
    }

    /**
     * The synthesized Done of an already-transitioned turn end ([stop], [noReply]); the flags moved
     * under [stateLock].
     */
    private fun emitDone(
        isError: Boolean,
        failure: Int? = null,
    ) {
        clearInFlight()
        sink.event(StreamEvent.Done(sessionId, isError, null, null, emptyList(), 0, failure))
    }

    private fun armWatchdog() {
        resetActivity()
        watchdog?.cancel()
        watchdog =
            scope.launch {
                kotlinx.coroutines.delay(noReplyMs)
                if (busy) noReply()
            }
    }

    /**
     * 2.0 item 23: one network state change seen by this chat's collector. Back online cancels any
     * pending offline park; a drop during a running turn starts the grace timer — or, while a tool or
     * approval legitimately pauses the turn, is remembered for the pause's end ([armSilence]).
     */
    private fun onNetworkChange(online: Boolean) {
        if (online) {
            activity.offlinePending = false
            offlineJob?.cancel()
            offlineJob = null
        } else if (busy && !isParked() && paused()) {
            activity.offlinePending = true
        } else if (busy && !isParked()) {
            scheduleOfflinePark()
        }
    }

    /** 2.0 item 23: after the grace, park only if the network is still down (a flap rides out). */
    private fun scheduleOfflinePark() {
        if (offlineJob?.isActive == true) return
        offlineJob =
            scope.launch {
                kotlinx.coroutines.delay(offlineGraceMs)
                if (busy && !isParked() && !network.isOnline()) {
                    if (paused()) {
                        activity.offlinePending = true
                    } else {
                        networkLost()
                    }
                }
            }
    }

    /**
     * 2.0 item 23: the network dropped mid-turn past the grace (or a paused turn unpaused still
     * offline). Like [silenceTimeout] the shared engine is stopped and the turn parks with the offline
     * notice; the kept messages resume on Continue / Send again, which re-checks the network first.
     * Only the last event's type is logged, never its content.
     */
    private fun networkLost() {
        DiagLog.error("ChatDshRun", "dsh turn parked: network lost (lastEvent=${activity.lastEvent()})")
        synchronized(jobs) { jobs.toList() }.forEach { it.cancel() }
        openedOn = null
        onClient = null
        engine.stop()
        // pending/turnMessages stay: they are what Continue / Send again resumes (parkTurnCurrent).
        parkTurnCurrent(R.string.chat_no_network, isError = true)
    }

    /** P0-06: (re)arms the silence timer; firing parks the turn ([silenceTimeout]). */
    private fun armSilence() {
        if (activity.offlinePending) {
            activity.offlinePending = false
            if (!network.isOnline()) {
                networkLost()
                return
            }
        }
        watchdog?.cancel()
        watchdog =
            scope.launch {
                kotlinx.coroutines.delay(silenceMs)
                if (busy && activity.producedOutput && !paused()) silenceTimeout()
            }
    }

    /**
     * P0-06: the turn produced output and then went silent past [silenceMs] with nothing legitimately running.
     * The engine is stopped like [noReply] (dsh cannot cancel one session; other chats park their turns
     * instead of losing them) and this turn parks: what was produced stays in the chat, and Continue /
     * Send again are offered. Only the last event's type is logged, never its content.
     */
    private fun silenceTimeout() {
        DiagLog.error("ChatDshRun", "dsh turn silent watchdog fired: lastEvent=${activity.lastEvent()}")
        synchronized(jobs) { jobs.toList() }.forEach { it.cancel() }
        openedOn = null
        onClient = null
        engine.stop()
        // pending/turnMessages stay: they are what Continue / Send again resumes (parkTurnCurrent).
        parkTurnCurrent(R.string.engine_turn_silent, isError = true)
    }

    /**
     * The model sent nothing since the prompt: the engine is stopped like [stop] (dsh cannot cancel one session) and
     * the turn ends with an error, so the chat shows why and Stop goes away; the next message resumes the session.
     */
    private fun noReply() {
        // Backup chain (3b-1): nothing was produced yet, so this timeout is the retryable kind and the engine
        // stays up for the backup attempt; only an exhausted chain ends the turn as before.
        val timeoutStarted =
            startFailover(dev.clavent.engine.FailoverReason.TIMEOUT_BEFORE_OUTPUT, null) { noReplyExhausted() }
        if (timeoutStarted) return
        noReplyExhausted()
    }

    private fun noReplyExhausted() {
        synchronized(jobs) { jobs.toList() }.forEach { it.cancel() }
        openedOn = null
        onClient = null
        engine.stop()
        val wasBusy =
            synchronized(stateLock) {
                pending.clear()
                claimed.clear()
                turnMessages.clear()
                parkedState = false
                val running = busyState
                busyState = false
                running
            }
        chatOnlyHold.clear()
        resetActivity()
        if (wasBusy) emitDone(isError = true, failure = R.string.chat_no_reply)
    }

    private fun attachments(images: List<Pair<String, String>>) = images.map { Attachment("image", "", it) }

    companion object {
        const val NO_REPLY_MS = 180_000L

        /** P0-06: default silence limit after a turn's first output (3 minutes, like [NO_REPLY_MS]). */
        const val SILENCE_MS = 180_000L

        /** 2.0 item 23: a mid-turn network drop shorter than this is ridden out by the engine's retries. */
        const val OFFLINE_GRACE_MS = 10_000L
    }
}
