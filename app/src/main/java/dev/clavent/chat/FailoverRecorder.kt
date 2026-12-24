package dev.clavent.chat

import dev.clavent.engine.DshRoute
import dev.clavent.engine.FailoverReason
import dev.clavent.engine.routeKey

/**
 * Records backup failovers into the [FailoverHistoryStore] (Stitch 32): route keys and the reason
 * kind only, never error text. [onFailover] is the chat's mid-turn switch hook;
 * [recordGateFailover] is the credential-gated first pick, whose reason kind is AUTH.
 */
internal class FailoverRecorder(
    private val store: FailoverHistoryStore,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    /** One switch to a backup route: from/to route keys and the reason kind, never error text. */
    val onFailover: (
        from: DshRoute?,
        to: DshRoute,
        reason: FailoverReason,
    ) -> Unit = { from, to, reason ->
        if (from != null) {
            store.record(
                FailoverHistoryStore.Event(
                    nowMillis(),
                    routeKey(from),
                    routeKey(to),
                    reason,
                ),
            )
        }
    }

    /** A credential-gated first pick: the primary was blocked, so the reason kind is AUTH. */
    val recordGateFailover: (
        from: DshRoute,
        to: DshRoute,
    ) -> Unit = { from, to -> onFailover(from, to, FailoverReason.AUTH) }
}
