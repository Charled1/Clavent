package dev.clavent.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * ROADMAP 3b-1 (backup model chain, P0): the failover decision table and the chain shape.
 *
 * A turn moves to a backup model only for a retryable model-side failure (quota/rate limit, overloaded/5xx, timeout
 * before any output, provider auth) and only when re-running the same prompt cannot repeat a side effect or override
 * the user: never after a tool call ran in the turn, never on a tool error, and never after the user stopped the turn,
 * a policy refusal or a loop-guard stop.
 */
class BackupModelChainTest {
    private val primary = DshRoute("prov-a", "model-a")
    private val backup1 = DshRoute("prov-b", "model-b")
    private val backup2 = DshRoute("prov-c", "model-c")
    private val backup3 = DshRoute("prov-d", "model-d")

    @Test fun `every retryable model-side failure retries`() {
        FailoverReason.entries.forEach { reason ->
            assertEquals("reason $reason", FailoverDecision.Retry(reason), decideFailover(FailoverFacts(reason)))
        }
    }

    @Test fun `a failure that is not model-side does not retry`() {
        assertEquals(
            FailoverDecision.Blocked(FailoverBlock.NOT_RETRYABLE),
            decideFailover(FailoverFacts(reason = null)),
        )
    }

    @Test fun `the user stop wins over every model-side failure`() {
        FailoverReason.entries.forEach { reason ->
            assertEquals(
                "reason $reason",
                FailoverDecision.Blocked(FailoverBlock.USER_STOPPED),
                decideFailover(FailoverFacts(reason, userStopped = true)),
            )
        }
    }

    @Test fun `a policy refusal does not retry`() {
        assertEquals(
            FailoverDecision.Blocked(FailoverBlock.POLICY_REFUSED),
            decideFailover(FailoverFacts(FailoverReason.AUTH, policyRefused = true)),
        )
    }

    @Test fun `a loop-guard stop does not retry`() {
        assertEquals(
            FailoverDecision.Blocked(FailoverBlock.LOOP_GUARD_STOP),
            decideFailover(FailoverFacts(FailoverReason.OVERLOADED, loopGuardStopped = true)),
        )
    }

    @Test fun `a tool call that already ran blocks every retry`() {
        // Re-running the same prompt would execute the tool a second time.
        FailoverReason.entries.forEach { reason ->
            assertEquals(
                "reason $reason",
                FailoverDecision.Blocked(FailoverBlock.TOOL_ALREADY_RAN),
                decideFailover(FailoverFacts(reason, toolAlreadyRan = true)),
            )
        }
    }

    @Test fun `a tool error does not retry`() {
        assertEquals(
            FailoverDecision.Blocked(FailoverBlock.TOOL_ERROR),
            decideFailover(FailoverFacts(FailoverReason.OVERLOADED, toolError = true)),
        )
    }

    @Test fun `a timeout after output does not retry, a timeout before output does`() {
        assertEquals(
            FailoverDecision.Retry(FailoverReason.TIMEOUT_BEFORE_OUTPUT),
            decideFailover(FailoverFacts(FailoverReason.TIMEOUT_BEFORE_OUTPUT)),
        )
        assertEquals(
            FailoverDecision.Blocked(FailoverBlock.OUTPUT_BEFORE_TIMEOUT),
            decideFailover(FailoverFacts(FailoverReason.TIMEOUT_BEFORE_OUTPUT, producedOutput = true)),
        )
    }

    @Test fun `output alone does not block a quota retry`() {
        // Only the timeout rule is output-sensitive: the model may have streamed text before a 429 ended the turn.
        assertEquals(
            FailoverDecision.Retry(FailoverReason.RATE_LIMIT),
            decideFailover(FailoverFacts(FailoverReason.RATE_LIMIT, producedOutput = true)),
        )
    }

    @Test fun `the chain keeps the configured order and caps at two backups`() {
        assertEquals(
            listOf(backup1, backup2),
            cleanBackupRoutes(primary, listOf(backup1, backup2, backup3)),
        )
    }

    @Test fun `the chain drops the primary and duplicates`() {
        assertEquals(
            // The first copy of a provider/model wins: effort does not make the plain one a second backup.
            listOf(backup1, DshRoute(backup2.provider, backup2.model, "high")),
            cleanBackupRoutes(
                primary,
                listOf(backup1, primary, backup1, DshRoute(backup2.provider, backup2.model, "high"), backup2),
            ),
        )
    }

    @Test fun `blank provider or model routes never enter the chain`() {
        assertEquals(
            listOf(backup1),
            cleanBackupRoutes(primary, listOf(DshRoute("", "x"), DshRoute("prov-x", " "), backup1)),
        )
    }

    @Test fun `the next backup is the first untried usable one in order`() {
        val withKeys = setOf("prov-b", "prov-c")
        val usable = { r: DshRoute -> r.provider in withKeys }
        assertEquals(backup1, nextBackup(primary, listOf(backup1, backup2), emptySet(), usable))
        assertEquals(backup2, nextBackup(primary, listOf(backup1, backup2), setOf(backup1), usable))
        assertNull(nextBackup(primary, listOf(backup1, backup2), setOf(backup1, backup2), usable))
    }

    @Test fun `a backup without credentials is skipped`() {
        // prov-b has no key and no signed-in account: usable is false there, so the chain moves on.
        val usable = { r: DshRoute -> r.provider != "prov-b" }
        assertEquals(backup2, nextBackup(primary, listOf(backup1, backup2), emptySet(), usable))
        assertNull(nextBackup(primary, listOf(backup1), emptySet(), usable))
    }

    @Test fun `the primary itself is never its own backup`() {
        assertNull(nextBackup(primary, listOf(primary), emptySet()) { true })
    }

    @Test fun `backup routes round-trip through the codec`() {
        val routes = listOf(backup1, DshRoute(backup2.provider, backup2.model, "high"))
        assertEquals(routes, BackupRoutesCodec.decode(BackupRoutesCodec.encode(routes)))
        assertEquals(emptyList<DshRoute>(), BackupRoutesCodec.decode(BackupRoutesCodec.encode(emptyList())))
        assertEquals(emptyList<DshRoute>(), BackupRoutesCodec.decode("garbage\n\nonly-one-field"))
    }

    @Test fun `the codec caps a hand-edited value at two backups`() {
        val stored = listOf(backup1, backup2, backup3).joinToString("\n") { SessionRouteCodec.encode(it) }
        assertEquals(listOf(backup1, backup2), BackupRoutesCodec.decode(stored))
    }
}
