package dev.clavent.policy

import dev.clavent.mcp.PhoneMcpEndpoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Tells task-originated phone-mcp calls apart from the chat's, so full approval mode never applies to a task
 * (spec: "Gözetimsiz görevler bu moddan etkilenmez").
 *
 * - dsh tasks (TaskEngine): each run gets its own phone-mcp bearer token ([register]); McpHttpServer runs a call
 *   that presents it inside its [Grant], and [verdict] then answers from the task's allow-list only: never asked,
 *   never auto-approved by either mode.
 * - every task (dsh or legacy Claude Code / OpenCode) opens a ref-counted window ([enterTask]). While any window is
 *   open, full mode is suspended for authenticated phone-mcp HTTP calls (marked with [PhoneMcp]). A task call without
 *   a live per-run grant asks the user; Autonomous never silently approves it. The chat engine's private stdin JSON-RPC
 *   approvals are not HTTP calls and keep full mode; a task cannot forge that in-process channel.
 * - a window closes only after the run's process tree is confirmed gone ([exitTaskWhenGone]). Overlapping runs keep
 *   it open until the last one ends. The 30-minute auto mode and the phone card behave as before full mode existed.
 */
class TaskCalls {
    /** A dsh task run's phone-mcp grant; also the coroutine context element its calls run in. */
    class Grant(val taskId: String, val allowed: Set<String>) : AbstractCoroutineContextElement(Grant) {
        companion object Key : CoroutineContext.Key<Grant>

        private val live = AtomicBoolean(true)
        private val gate = Any()
        private var activeLeases = 0

        fun isLive() = live.get()

        fun revoke() {
            // Block new leases immediately, then wait for every already-admitted call to finish. The monitor is
            // held only for short counter transitions, never across a coroutine suspension or dispatcher migration.
            live.set(false)
            var interrupted = false
            synchronized(gate) {
                while (activeLeases > 0) {
                    try {
                        (gate as Object).wait()
                    } catch (_: InterruptedException) {
                        interrupted = true
                    }
                }
            }
            if (interrupted) Thread.currentThread().interrupt()
        }

        suspend fun <T> withLease(block: suspend () -> T): T? {
            synchronized(gate) {
                if (!live.get()) return null
                activeLeases += 1
            }
            try {
                return block()
            } finally {
                synchronized(gate) {
                    activeLeases -= 1
                    if (activeLeases == 0) (gate as Object).notifyAll()
                }
            }
        }

        /** Phone tools may be listed bare (`notif_read`) or as the engine names them (`mcp__phone__notif_read`). */
        fun allows(tool: String) = tool in allowed || "mcp__phone__$tool" in allowed
    }

    /** Instance identity ties a pending approval to the WebView that requested it. */
    class MiniApp(val id: String, val name: String) : AbstractCoroutineContextElement(MiniApp) {
        companion object Key : CoroutineContext.Key<MiniApp>
    }

    /**
     * A call made by a tool the agent wrote and the user approved (ADR-0109). [may] is the list of phone tools shown to
     * the user with its code: inside it nothing is asked again, outside it nothing runs, and no card opens either way.
     */
    class OwnTool(
        val id: String,
        val may: Set<String>,
    ) : AbstractCoroutineContextElement(OwnTool) {
        companion object Key : CoroutineContext.Key<OwnTool>
    }

    /** An authenticated phone-mcp HTTP call; full approval is suspended for this transport while a task runs. */
    class PhoneMcp : AbstractCoroutineContextElement(PhoneMcp) {
        companion object Key : CoroutineContext.Key<PhoneMcp>
    }

    /** A card that is a warning, not a permission (audit C.11): full approval and auto mode never answer it. */
    class AlwaysAsk : AbstractCoroutineContextElement(AlwaysAsk) {
        companion object Key : CoroutineContext.Key<AlwaysAsk>
    }

    /**
     * This one approval is outward (sends / acts towards other people): auto mode must show the card, but
     * full approval and the user's quiet window still may answer it. Unlike [AlwaysAsk] it is no warning.
     */
    class Outward : AbstractCoroutineContextElement(Outward) {
        companion object Key : CoroutineContext.Key<Outward>
    }

    /**
     * Nothing stands still while this card waits, so time never answers it (ADR-0149): no countdown, no refusal because
     * the user was away. Whoever asks takes the card back when the question no longer matters.
     */
    class Patient : AbstractCoroutineContextElement(Patient) {
        companion object Key : CoroutineContext.Key<Patient>
    }

    /** Only the user answers this card (ADR-0042 unmarked password field): not full approval, auto mode or a task grant. */
    class UserOnly : AbstractCoroutineContextElement(UserOnly) {
        companion object Key : CoroutineContext.Key<UserOnly>
    }

    /**
     * The steps of one admitted `screen_do` call (ADR-0097). It answers only the ordinary question of a step the
     * series itself was already allowed for, and it never opens a card: a step that needs its own stops the series.
     * [pkg] is the app the series was allowed in; [carded] is true when the user saw its steps on a card.
     */
    class Series(
        val pkg: String,
        val carded: Boolean,
    ) : AbstractCoroutineContextElement(Series) {
        companion object Key : CoroutineContext.Key<Series>

        private val card = AtomicBoolean(false)

        /** A step was refused because it needs a card of its own. */
        val needsCard: Boolean get() = card.get()

        fun markNeedsCard() {
            card.set(true)
        }

        /** The step's ordinary question: covered by a card that listed it, else only on screen in the same app. */
        fun coversPlain(
            pkg: String?,
            group: String,
        ): Boolean = carded || (group == "screen" && pkg == this.pkg)

        /** An app's ask rule: covered for taps in the app it was asked in, never for sending or another app. */
        fun coversAccess(
            pkg: String?,
            tap: Boolean,
        ): Boolean = tap && pkg == this.pkg
    }

    /**
     * One phone tool call's card outcome: set only when ApprovalCenter showed a card for this call and the user
     * answered yes on it — never for a mode, scoped-grant or quiet-window answer, which show no card. The dispatch
     * layer reads it after the tool ran; a missing element (dispatchers outside phone-mcp) simply never marks.
     */
    class CardApproved : AbstractCoroutineContextElement(CardApproved) {
        companion object Key : CoroutineContext.Key<CardApproved>

        private val approved = AtomicBoolean(false)

        fun markApproved() {
            approved.set(true)
        }

        fun isApproved(): Boolean = approved.get()
    }

    /**
     * The chat turn an authenticated main-token call belongs to (audit C.11, mcp.ChatTurns): its generation
     * inside its own chat ([session]), so two chats running at once expire independently. A null [session]
     * is the legacy session-less stamp, resolved against the registry's last allocation.
     */
    class ChatTurn(
        val generation: Long,
        val session: String? = null,
    ) : AbstractCoroutineContextElement(ChatTurn) {
        companion object Key : CoroutineContext.Key<ChatTurn>
    }

    /**
     * ADR-0064: what a scoped user grant (if any) would cover for this call. [PolicyEngine] computes it from the
     * tool, the foreground package ([DeviceGuard]) and a verified recipient — never from
     * model-supplied package or free-text destination fields. [target] is present only when the recipient was
     * verified against the contact book; its fingerprint binds the grant, its masked form is only for display.
     */
    class ApprovalScope(
        /** Tool name with the `mcp__phone__` prefix stripped (the [Grant.allows] normalization). */
        val tool: String,
        /** Foreground package at decision time; empty when there is none. Never read from args. */
        val pkg: String,
        val pkgLabel: String?,
        val kind: Kind,
        /** App action class (READ/TAP/SEND) or null when the call does not act on an app. */
        val action: String?,
        val target: Target?,
    ) : AbstractCoroutineContextElement(ApprovalScope) {
        /** A recipient the device verified (contact book): [fingerprint] of its number, display-only rest. */
        data class Target(
            val fingerprint: String,
            val masked: String?,
            val label: String?,
        )

        enum class Kind { MESSAGE, SCREEN, MONEY, LOCK, SYSTEM, OTHER }

        /** Only message and screen cards can be answered (or created) by a scoped grant (ADR-0064 §4.2). */
        fun eligibleKind() = kind == Kind.MESSAGE || kind == Kind.SCREEN

        companion object Key : CoroutineContext.Key<ApprovalScope>
    }

    enum class Verdict { APPROVE, DENY, ASK }

    private val tokens = ConcurrentHashMap<String, Grant>()
    private val taskRuns = AtomicInteger()
    private val random = SecureRandom()

    /** Where grant decisions are recorded (the on-device audit log); set by the app. */
    @Volatile var audit: (String) -> Unit = {}

    /** A fresh bearer token for one dsh task run; [unregister] it as soon as the run ends. Never logged. */
    fun register(grant: Grant): String {
        val token = ByteArray(24).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }
        tokens[token] = grant
        return token
    }

    fun unregister(token: String) {
        tokens.remove(token)?.revoke()
    }

    fun activeGrants(): Int = tokens.values.count { it.isLive() }

    /** Null means no task grant (the chat's main bearer); otherwise the grant must still be live. */
    fun isLive(grant: Grant?) = grant == null || grant.isLive()

    /** The grant whose token an `Authorization` header presents (constant-time compare), or null. */
    fun grantFor(authorization: String?): Grant? {
        authorization ?: return null
        val presented = authorization.toByteArray()
        var hit: Grant? = null
        for ((token, grant) in tokens) {
            if (grant.isLive() && MessageDigest.isEqual("Bearer $token".toByteArray(), presented)) hit = grant
        }
        return hit
    }

    /**
     * F2 probe (ADR-0065): the live task token whose HMAC of [nonce] equals [proof], or null. Token strings
     * never leave this process, so a squatter on the port cannot learn one from a probe.
     */
    fun matchingToken(
        nonce: String,
        proof: String?,
        port: Int,
    ): String? {
        if (proof.isNullOrEmpty()) return null
        val presented = proof.toByteArray(Charsets.UTF_8)
        return tokens.entries.firstOrNull { (token, grant) ->
            grant.isLive() &&
                MessageDigest.isEqual(
                    PhoneMcpEndpoint.proofHex(token, port, nonce).toByteArray(Charsets.UTF_8),
                    presented,
                )
        }?.key
    }

    val taskRunning: Boolean get() = taskRuns.get() > 0

    private val _taskRunning = MutableStateFlow(false)

    /** [taskRunning] as a flow, so watchers react to task windows instead of polling the counter. */
    val taskRunningFlow: StateFlow<Boolean> = _taskRunning

    /** Runs a task whose process lifetime is already bounded by [block]; full mode is off for phone-mcp meanwhile. */
    inline fun <T> task(block: () -> T): T {
        enterTask()
        try {
            return block()
        } finally {
            exitTask()
        }
    }

    // Synchronized so the flow mirror can never latch the wrong side of a racing enter/exit pair.
    @Synchronized
    fun enterTask() {
        taskRuns.incrementAndGet()
        _taskRunning.value = true
    }

    @Synchronized
    fun exitTask() {
        _taskRunning.value = taskRuns.updateAndGet { if (it > 0) it - 1 else 0 } > 0
    }

    /**
     * Leaves one task window only once every pid in [pids] is gone. Returns at once: when some are still alive (or
     * cannot be checked), a poller on [scope] keeps full mode off and closes the window when they have exited. A
     * cancelled poller leaves the window open (fails safe: full mode stays off until the app restarts).
     * When [unknown] is true the lifetime cannot be established, so the window deliberately remains open.
     */
    fun exitTaskWhenGone(
        pids: Collection<Long>,
        alive: (Long) -> Boolean,
        scope: CoroutineScope,
        pollMs: Long = 1_000L,
        log: (String) -> Unit = {},
        unknown: Boolean = false,
    ) {
        if (unknown) {
            log("task process lifetime could not be verified; full approval stays off until the app restarts")
            return
        }

        fun live(pid: Long) = runCatching { alive(pid) }.getOrDefault(true)
        val left = pids.filter(::live)
        if (left.isEmpty()) {
            exitTask()
            return
        }
        log("${left.size} task process(es) still alive after the run; full approval stays off until they exit")
        scope.launch {
            while (left.any(::live)) delay(pollMs)
            exitTask()
        }
    }

    /**
     * Dynamic form of [exitTaskWhenGone]: [candidates] re-enumerates all same-uid processes that may belong to the
     * run, so reparented orphans and children forked by a survivor are included. A failed inspection leaves the
     * window open (fail closed); the caller has already revoked any per-run bearer token.
     */
    fun exitTaskWhenGone(
        candidates: () -> Result<Set<Long>>,
        scope: CoroutineScope,
        pollMs: Long = 1_000L,
        log: (String) -> Unit = {},
    ) {
        val first = candidates()
        if (first.isFailure) {
            log("task process lifetime could not be verified; full approval stays off until the app restarts")
            return
        }
        if (first.getOrDefault(emptySet()).isEmpty()) {
            exitTask()
            return
        }
        log("task processes still alive after the run; full approval stays off until they exit")
        scope.launch {
            while (true) {
                delay(pollMs)
                val next = candidates()
                if (next.isFailure) return@launch
                if (next.getOrDefault(emptySet()).isEmpty()) {
                    exitTask()
                    return@launch
                }
            }
        }
    }

    /** What the approval center does with [tool] before (or instead of) asking the user. */
    fun verdict(
        tool: String,
        autoActive: Boolean,
        fullActive: Boolean,
        grant: Grant?,
        phoneMcp: Boolean = false,
    ): Verdict {
        if (grant != null) {
            if (!grant.isLive()) return Verdict.DENY
            val allowed = grant.allows(tool)
            try {
                audit("phone task=${grant.taskId} tool=$tool ${if (allowed) "ALLOW" else "DENY"} via=task allow-list")
            } catch (e: Exception) {
                // An audit sink failure must not change the decision.
            }
            return if (allowed) Verdict.APPROVE else Verdict.DENY
        }
        if (tool.startsWith("mcp__") && !tool.startsWith("mcp__phone__")) return Verdict.ASK
        if (phoneMcp && taskRunning) return Verdict.ASK
        val full = fullActive && (!phoneMcp || !taskRunning)
        return if (AutoPolicy.approves(tool, autoActive, full)) Verdict.APPROVE else Verdict.ASK
    }

    companion object {
        /** The app's one instance: TaskRunner, TaskEngine, ApprovalCenter and McpHttpServer share it. */
        val shared = TaskCalls()
    }
}
