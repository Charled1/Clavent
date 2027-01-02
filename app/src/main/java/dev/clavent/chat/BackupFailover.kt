package dev.clavent.chat

import dev.clavent.diag.DiagLog
import dev.clavent.engine.DshRoute
import dev.clavent.engine.FailoverBlock
import dev.clavent.engine.FailoverDecision
import dev.clavent.engine.FailoverFacts
import dev.clavent.engine.FailoverReason
import dev.clavent.engine.decideFailover
import dev.clavent.engine.mayReadOn
import dev.clavent.engine.nextBackup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/**
 * What a chat turn needs to fail over to a backup model (ROADMAP 3b-1): the configured chain, whether a route can
 * run at all (its provider is set up), and the credential gate a route must pass before it may answer. Wired by
 * [ChatSession] from Settings and the app's providers; null in [ChatDshRun] disables failover entirely.
 */
class BackupFailoverSource(
    val backups: () -> List<DshRoute>,
    val usable: (DshRoute) -> Boolean,
    val credentialCheck: suspend (DshRoute) -> Int?,
    /** A turn re-runs on [to] after failing with [reason]; [from] is null when its route is unknown. History only. */
    val onFailover: (
        from: DshRoute?,
        to: DshRoute,
        reason: FailoverReason,
    ) -> Unit = { _, _, _ -> },
    /** The chat holds health or money records, so only models of the same company may read it on. */
    val privateData: () -> Boolean = { false },
    /** Told when a backup stood ready but the records kept the turn where it was. */
    val onKept: () -> Unit = {},
)

/** Maps the chat's provider classification onto the engine's failover reasons; the rest is not model-side retryable. */
fun failoverReasonFor(kind: ProviderErrorKind): FailoverReason? =
    when (kind) {
        ProviderErrorKind.RATE_LIMIT -> FailoverReason.RATE_LIMIT
        ProviderErrorKind.SERVER -> FailoverReason.OVERLOADED
        ProviderErrorKind.TIMEOUT -> FailoverReason.TIMEOUT_BEFORE_OUTPUT
        ProviderErrorKind.AUTH -> FailoverReason.AUTH
        ProviderErrorKind.EMPTY, ProviderErrorKind.NETWORK, ProviderErrorKind.UNKNOWN -> null
    }

/** What the turn in flight has already done, as the failover decision needs to know it. */
internal enum class TurnFact { OUTPUT, TOOL_USE, TOOL_ERROR, USER_STOPPED }

/** The failed attempt's prompt, as the backup attempt re-runs it: same text, images and mode, new route. */
internal data class FailoverStarter(
    val text: String,
    val images: List<Pair<String, String>>,
    val mode: JsonObject?,
    val route: DshRoute?,
)

/**
 * The backup attempts of one chat turn (ROADMAP 3b-1), kept out of [ChatDshRun] so the turn state machine stays
 * the size it was. The host owns the turn lists and the delivery; this runner owns only the failover facts (what
 * the turn already did) and the routes already tried in it. Policy refusals and loop-guard stops never reach the
 * decision with a retryable reason: they surface as tool results (a tool already ran, often in error), which the
 * engine's decision table blocks on.
 */
internal class BackupFailoverRunner(
    private val scope: CoroutineScope,
    private val track: (Job) -> Unit,
    private val starterOf: () -> FailoverStarter?,
    private val sinkFallback: (
        to: DshRoute,
        reason: FailoverReason,
        error: String?,
    ) -> Unit,
    private val rerun: (
        starter: FailoverStarter,
        candidate: DshRoute,
    ) -> Unit,
) {
    @Volatile private var producedOutput = false

    @Volatile private var toolRan = false

    @Volatile private var toolError = false

    @Volatile private var userStopped = false

    private val tried = HashSet<DshRoute>()

    /** A new user turn starts: every fact and every tried route belongs to the turn that just ended. */
    fun resetTurn() {
        producedOutput = false
        toolRan = false
        toolError = false
        userStopped = false
        synchronized(tried) { tried.clear() }
    }

    /** A backup attempt starts: its own facts are fresh, but the routes tried so far stay tried. */
    fun resetAttempt() {
        producedOutput = false
        toolRan = false
        toolError = false
    }

    /** Records one thing the turn in flight has done (output, a tool call, its failure, the user's stop). */
    fun note(fact: TurnFact) {
        when (fact) {
            TurnFact.OUTPUT -> producedOutput = true
            TurnFact.TOOL_USE -> toolRan = true
            TurnFact.TOOL_ERROR -> toolError = true
            TurnFact.USER_STOPPED -> userStopped = true
        }
    }

    /**
     * Decides on the facts gathered so far whether this failed attempt may move to the next backup route. True
     * means a backup attempt is running (its own failure decides again) or, when no candidate passes its
     * credential check, [onExhausted] runs the original ending. False leaves the caller on today's path untouched.
     */
    fun start(
        source: BackupFailoverSource,
        reason: FailoverReason,
        error: String?,
        onExhausted: () -> Unit,
    ): Boolean {
        val starter = starterOf()
        val kept = source.privateData() && starter != null && nextCandidate(source, starter) == null && nextCandidate(source, starter, all = true) != null
        val facts =
            FailoverFacts(
                reason = reason,
                userStopped = userStopped,
                toolError = toolError,
                toolAlreadyRan = toolRan,
                producedOutput = producedOutput,
                privateData = kept,
            )
        val decision = decideFailover(facts)
        if (decision == FailoverDecision.Blocked(FailoverBlock.PRIVATE_DATA)) source.onKept()
        val started =
            starter != null &&
                decision is FailoverDecision.Retry &&
                nextCandidate(source, starter) != null
        if (started) {
            starter.route?.let { route -> synchronized(tried) { tried += route } }
            val job = scope.launch { runAttempts(source, starter, reason, error, onExhausted) }
            track(job)
        }
        return started
    }

    private fun nextCandidate(
        source: BackupFailoverSource,
        starter: FailoverStarter,
        all: Boolean = false,
    ): DshRoute? =
        nextBackup(
            starter.route,
            mayReadOn(starter.route, source.backups(), !all && source.privateData()),
            synchronized(tried) { tried.toSet() },
            source.usable,
        )

    /**
     * Tries each remaining backup in order: a candidate whose credential check blocks it is skipped (and never
     * retried this turn); the first candidate that passes re-runs the starter on the same session.
     */
    private suspend fun runAttempts(
        source: BackupFailoverSource,
        starter: FailoverStarter,
        reason: FailoverReason,
        error: String?,
        onExhausted: () -> Unit,
    ) {
        val outcome = runCatching { attemptLoop(source, starter, reason, error) }
        val failure = outcome.exceptionOrNull()
        if (failure is CancellationException) throw failure
        if (failure != null) DiagLog.error("ChatDshRun", "backup failover failed: ${failure.javaClass.simpleName}")
        if (outcome.getOrNull() != true) onExhausted()
    }

    /** Tries the remaining backups in order; true once one of them carries the turn. */
    private suspend fun attemptLoop(
        source: BackupFailoverSource,
        starter: FailoverStarter,
        reason: FailoverReason,
        error: String?,
    ): Boolean {
        var rerouted = false
        var searching = true
        while (searching && !rerouted) {
            val candidate = nextCandidate(source, starter)
            if (candidate == null) {
                searching = false
            } else {
                // Marked before the credential check: a blocked candidate is never picked again this turn.
                synchronized(tried) { tried += candidate }
                if (!credentialBlocked(source, candidate)) {
                    source.onFailover(starter.route, candidate, reason)
                    sinkFallback(candidate, reason, error)
                    rerun(starter, candidate)
                    rerouted = true
                }
            }
        }
        return rerouted
    }

    /** Whether [candidate] must not answer: its credential gate blocks it (or could not be read at all). */
    private suspend fun credentialBlocked(
        source: BackupFailoverSource,
        candidate: DshRoute,
    ): Boolean {
        val checked = runCatching { source.credentialCheck(candidate) }
        val failure = checked.exceptionOrNull()
        if (failure is CancellationException) throw failure
        if (failure != null) {
            DiagLog.error("ChatDshRun", "backup credential check failed: ${failure.javaClass.simpleName}")
        }
        return failure != null || checked.getOrNull() != null
    }
}
