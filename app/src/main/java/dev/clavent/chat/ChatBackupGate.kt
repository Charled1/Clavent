package dev.clavent.chat

import dev.clavent.R
import dev.clavent.engine.DshRoute
import dev.clavent.engine.FailoverReason
import dev.clavent.engine.TurnOutcome
import dev.clavent.engine.nextBackup
import dev.clavent.engine.routeKey

/**
 * The credential gate of a new chat turn and the mid-turn failover notes (ROADMAP 3b-1, extracted
 * from ChatSession.ChatRun): when the primary route is blocked (no key, signed out), the first
 * backup that passes the same gate takes the turn; a turn that fails over mid-turn is noted and
 * its route recorded. The host supplies the backup chain, the gate and the notice/outcome sinks.
 */
internal class ChatBackupGate(
    private val backups: () -> List<DshRoute>,
    private val usable: (DshRoute) -> Boolean,
    private val credentialCheck: suspend (DshRoute) -> Int?,
    private val sink: Sink,
) {
    /** What the chat does with a gate decision: notices in the chat and turn-outcome records. */
    interface Sink {
        /** A localized line (string resource [res] with [args]) for a notice or an outcome's error text. */
        fun text(
            res: Int,
            vararg args: Any,
        ): String

        /** Shows [line] as a plain notice in the chat. */
        fun notice(line: String)

        /** Records one finished attempt's outcome (the blocked primary of a gate switch). */
        fun recordOutcome(outcome: TurnOutcome?)

        /** Records the running turn's attempt as failed with [error] (a mid-turn switch). */
        fun recordFailedAttempt(error: String?)

        /** The turn now runs on [route]: it becomes the turn's route for its outcome. */
        fun switchTurnRoute(route: DshRoute)

        /** A credential-gated first pick switched [from] to [to]: history only, reason AUTH. */
        fun recordGateSwitch(
            from: DshRoute,
            to: DshRoute,
        )
    }

    /**
     * The credential gate of a new turn (3b-1): when [primary] is blocked (no key, signed out), the
     * first backup that passes the same gate takes this turn instead; the blocked primary is
     * recorded as failed with the refusal's own text. No candidate passing leaves the block exactly
     * as before.
     */
    suspend fun withBackup(
        primary: DshRoute,
        block: Int?,
    ): Pair<DshRoute, Int?> {
        var picked = primary to block
        var tried = setOf(primary)
        var searching = block != null
        while (searching) {
            val candidate = nextBackup(primary, backups(), tried) { usable(it) }
            if (candidate == null) {
                searching = false
            } else {
                tried += candidate
                if (runCatching { credentialCheck(candidate) }.getOrNull() == null) {
                    sink.recordOutcome(TurnOutcome(routeKey(primary), false, block?.let { sink.text(it) }))
                    switchNotice(candidate, FailoverReason.AUTH)
                    sink.recordGateSwitch(primary, candidate)
                    picked = candidate to null
                    searching = false
                }
            }
        }
        return picked
    }

    /** 3b-1: a turn moved to a backup model — record the failed attempt on its route, note the switch. */
    fun onFallback(
        to: DshRoute,
        reason: FailoverReason,
        error: String?,
    ) {
        sink.recordFailedAttempt(error)
        sink.switchTurnRoute(to)
        switchNotice(to, reason)
    }

    /** The notice that a turn moved to a backup route, with its short reason word. */
    private fun switchNotice(
        to: DshRoute,
        reason: FailoverReason,
    ) {
        sink.notice(
            sink.text(R.string.chat_backup_switched, routeKey(to), reasonText(reason)),
        )
    }

    /** The short reason word of a backup switch, in the user's language (ROADMAP 3b-1). */
    private fun reasonText(reason: FailoverReason): String =
        sink.text(
            when (reason) {
                FailoverReason.RATE_LIMIT -> R.string.backup_reason_rate_limit
                FailoverReason.OVERLOADED -> R.string.backup_reason_overloaded
                FailoverReason.TIMEOUT_BEFORE_OUTPUT -> R.string.backup_reason_timeout
                FailoverReason.AUTH -> R.string.backup_reason_auth
            },
        )
}
