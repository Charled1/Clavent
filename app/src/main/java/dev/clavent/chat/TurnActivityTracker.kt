package dev.clavent.chat

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The silence-watchdog bookkeeping of one chat's turns (P0-06, extracted from [ChatDshRun]): which events count
 * as model output, which ones legitimately pause the timer (a running tool, a waiting approval), and when the
 * turn's activity state resets. The host owns the timers themselves; this tracker only reports through
 * [cancelWatchdog], [armSilenceTimer] and [onOutput] (the backup chain's output fact).
 */
class TurnActivityTracker(
    private val cancelWatchdog: () -> Unit,
    private val armSilenceTimer: () -> Unit,
    private val onOutput: () -> Unit,
) {
    /** The turn produced model/tool output, so the silence watchdog (not the no-reply timer) governs it. */
    @Volatile var producedOutput = false

    /**
     * The network dropped while a tool/approval legitimately paused the turn, so the offline park is deferred
     * to the pause's end (the host's armSilence) instead of interrupting the wait.
     */
    @Volatile var offlinePending = false

    /** `type` of the last event seen (diagnostics only — never event content). */
    @Volatile private var lastEventType: String? = null

    /** Tool calls started but not yet answered (`tool/call` ids); guarded by itself. */
    private val openTools = mutableSetOf<String>()

    /** Approvals asked but not yet decided (`approval/asked` ids); guarded by itself. */
    private val pendingApprovals = mutableSetOf<String>()

    /** The last event's type for diagnostics, or "none" before the first event. */
    fun lastEvent(): String = lastEventType ?: "none"

    /** Clears the activity state (new turn, turn over, chat gone). */
    fun reset() {
        producedOutput = false
        offlinePending = false
        lastEventType = null
        synchronized(openTools) { openTools.clear() }
        synchronized(pendingApprovals) { pendingApprovals.clear() }
    }

    /** A tool call is running or an approval waits for the user — legitimate waits, never silence. */
    fun paused(): Boolean =
        synchronized(openTools) { openTools.isNotEmpty() } ||
            synchronized(pendingApprovals) { pendingApprovals.isNotEmpty() }

    /**
     * Watchdog bookkeeping for one engine event of this session. The first non-bookkeeping event is the turn's
     * first output: the no-reply timer gives way to the silence timer. Afterwards, activity events (any
     * non-bookkeeping event, plus the [HEARTBEAT] step events) re-arm the silence timer, while bookkeeping
     * events never do. Events that pause or end the timer are handled by [onGatedActivity].
     */
    fun onActivity(
        type: String?,
        event: JsonObject,
    ) {
        lastEventType = type
        if (type == null || onGatedActivity(type, event)) return
        val countsAsOutput = type !in BOOKKEEPING
        if (countsAsOutput) producedOutput = true
        if (countsAsOutput) onOutput()
        val isActivity = countsAsOutput || type in HEARTBEAT
        if (producedOutput && !paused() && isActivity) armSilenceTimer()
    }

    /**
     * The events that gate the silence timer, handled apart from the plain activity above. Returns true when
     * [type] was handled here. An open tool call or a waiting approval pauses the timer (a running tool, an
     * approval inside it, and an ask-user question are legitimate waits); the result/decision that leaves
     * nothing gated re-arms it. Turn end disarms and clears the activity state.
     */
    private fun onGatedActivity(
        type: String,
        event: JsonObject,
    ): Boolean {
        val data = event["data"] as? JsonObject
        return when (type) {
            "turn/end", "app/error" -> {
                cancelWatchdog()
                reset()
                true
            }
            "approval/asked" -> {
                producedOutput = true
                synchronized(pendingApprovals) { pendingApprovals += data?.str("id").orEmpty() }
                cancelWatchdog()
                true
            }
            "approval/decided" -> {
                synchronized(pendingApprovals) { pendingApprovals -= data?.str("id").orEmpty() }
                if (producedOutput && !paused()) armSilenceTimer()
                true
            }
            "tool/call" -> {
                producedOutput = true
                synchronized(openTools) { openTools += data?.str("callId").orEmpty() }
                cancelWatchdog()
                true
            }
            "tool/result" -> {
                producedOutput = true
                val id = (data?.get("message") as? JsonObject)?.str("toolCallId").orEmpty()
                synchronized(openTools) { openTools -= id }
                if (!paused()) armSilenceTimer()
                true
            }
            else -> false
        }
    }

    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull

    companion object {
        /**
         * Step heartbeats: before the first output they never disarm the no-reply timer; after it, each proves
         * the engine alive and re-arms the silence timer.
         */
        private val HEARTBEAT = setOf("step/start", "step/end")

        /**
         * Events the engine sends on its own before the model works; any other event counts as model output. The
         * app gets no token stream (a step arrives whole as assistant/message), so limits leave room for a step.
         */
        private val BOOKKEEPING =
            setOf(
                "permission/preset",
                "sandbox/mode",
                "approval/policy",
                "agent/inbox/spliced",
                "turn/start",
                "step/start",
                "user/message",
                "session/title",
            )
    }
}
