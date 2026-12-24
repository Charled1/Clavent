package dev.clavent.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/** ADR-0064: scoped approval grants — scope keys, expiry, rate limit, new-recipient rule, audit. */
class ApprovalGrantsTest {
    private var wall = 1_700_000_000_000L
    private var elapsed = 100_000L
    private val auditLines = mutableListOf<String>()

    private fun grants() =
        ApprovalGrants(
            wall = { wall },
            elapsed = { elapsed },
            audit = { auditLines += it },
        )

    private fun scope(
        tool: String = "screen_type",
        pkg: String = "com.whatsapp",
        kind: TaskCalls.ApprovalScope.Kind = TaskCalls.ApprovalScope.Kind.SCREEN,
        action: String? = "SEND",
        target: String? = null,
    ): TaskCalls.ApprovalScope {
        val verified = target?.let { TaskCalls.ApprovalScope.Target(it, null, null) }
        return TaskCalls.ApprovalScope(tool, pkg, "WhatsApp", kind, action, verified)
    }

    private fun answered(a: GrantAnswer) = a is GrantAnswer.Answered

    @Test fun `an hour grant answers the same app and action only`() {
        val g = grants()
        g.create(scope(), GrantSpan.HOUR, turnKey = null, origin = "card")
        assertTrue(answered(g.answerExplicit(scope())))
        assertFalse(answered(g.answerExplicit(scope(pkg = "org.telegram.messenger"))))
        assertFalse(answered(g.answerExplicit(scope(action = "TAP"))))
        // The tool may differ inside one app+action (the hour key is app + action class).
        assertTrue(answered(g.answerExplicit(scope(tool = "screen_tap"))))
    }

    @Test fun `money lock and system kinds never answer from a grant`() {
        val g = grants()
        g.create(scope(), GrantSpan.HOUR, turnKey = null, origin = "card")
        listOf(
            TaskCalls.ApprovalScope.Kind.MONEY,
            TaskCalls.ApprovalScope.Kind.LOCK,
            TaskCalls.ApprovalScope.Kind.SYSTEM,
            TaskCalls.ApprovalScope.Kind.OTHER,
        ).forEach { kind -> assertFalse("$kind", answered(g.answerExplicit(scope(kind = kind)))) }
    }

    @Test fun `a task grant answers only its turn tool app and target`() {
        val g = grants()
        val r1 = ApprovalGrants.fingerprint("+90 555 111 22 33")
        g.create(scope(target = r1), GrantSpan.TASK, turnKey = "turn:7", origin = "card")
        assertTrue(answered(g.answerTask(scope(target = r1), "turn:7")))
        assertFalse(answered(g.answerTask(scope(target = r1), "turn:8")))
        assertFalse(answered(g.answerTask(scope(target = ApprovalGrants.fingerprint("05554443322")), "turn:7")))
        assertFalse(answered(g.answerTask(scope(tool = "notif_reply", target = r1), "turn:7")))
        assertFalse(answered(g.answerTask(scope(pkg = "org.telegram.messenger", target = r1), "turn:7")))
    }

    @Test fun `an always grant is bound to the verified recipient fingerprint`() {
        val g = grants()
        val r1 = ApprovalGrants.fingerprint("+90 555 111 22 33")
        val r2 = ApprovalGrants.fingerprint("+90 555 999 88 77")
        g.create(scope(target = r1), GrantSpan.ALWAYS, turnKey = null, origin = "card")
        assertTrue(answered(g.answerExplicit(scope(target = r1))))
        assertFalse(answered(g.answerExplicit(scope(target = r2))))
        assertFalse(answered(g.answerExplicit(scope())))
    }

    @Test fun `always needs a verified target to be created`() {
        val g = grants()
        try {
            g.create(scope(), GrantSpan.ALWAYS, turnKey = null, origin = "card")
            fail("expected require")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message?.contains("recipient") == true)
        }
    }

    @Test fun `money lock and system kinds can never carry a grant`() {
        val g = grants()
        listOf(
            TaskCalls.ApprovalScope.Kind.MONEY,
            TaskCalls.ApprovalScope.Kind.LOCK,
            TaskCalls.ApprovalScope.Kind.SYSTEM,
            TaskCalls.ApprovalScope.Kind.OTHER,
        ).forEach { kind ->
            try {
                g.create(scope(kind = kind), GrantSpan.HOUR, turnKey = null, origin = "card")
                fail("expected require for $kind")
            } catch (expected: IllegalArgumentException) {
                assertTrue("$kind", expected.message?.contains("message and screen") == true)
            }
        }
        assertTrue(g.live().isEmpty())
    }

    @Test fun `an hour grant expires on wall time and audits EXPIRE`() {
        val g = grants()
        g.create(scope(), GrantSpan.HOUR, turnKey = null, origin = "card")
        wall += ApprovalGrants.HOUR_MS
        assertFalse(answered(g.answerExplicit(scope())))
        assertTrue(auditLines.any { it.contains("action=EXPIRE") })
        assertTrue(g.live().isEmpty())
    }

    @Test fun `a rolled back wall clock cannot extend a grant past its monotone deadline`() {
        val g = grants()
        g.create(scope(), GrantSpan.HOUR, turnKey = null, origin = "card")
        wall -= 3_600_000L // clock set back an hour
        elapsed += ApprovalGrants.HOUR_MS // but an hour really passed
        assertFalse(answered(g.answerExplicit(scope())))
    }

    @Test fun `a task grant is capped at thirty minutes`() {
        val g = grants()
        g.create(scope(), GrantSpan.TASK, turnKey = "turn:1", origin = "card")
        wall += ApprovalGrants.TASK_MAX_MS
        assertFalse(answered(g.answerTask(scope(), "turn:1")))
    }

    @Test fun `a second grant for the same key keeps the earlier expiry`() {
        val g = grants()
        val first = g.create(scope(), GrantSpan.HOUR, turnKey = null, origin = "card")
        wall += 10 * 60_000L
        val second = g.create(scope(), GrantSpan.HOUR, turnKey = null, origin = "card again")
        assertEquals(first.id, second.id)
        assertEquals(first.expiresAt, second.expiresAt)
    }

    @Test fun `three sends in three minutes pass, the fourth is rate limited`() {
        val g = grants()
        val rec = g.create(scope(), GrantSpan.HOUR, turnKey = null, origin = "card")
        repeat(3) {
            assertTrue(answered(g.answerExplicit(scope())))
            assertTrue(g.use(rec.id))
        }
        val fourth = g.answerExplicit(scope())
        assertTrue(fourth is GrantAnswer.RateLimited)
        // The window slides: three minutes later sends pass again.
        wall += ApprovalGrants.RATE_WINDOW_MS
        assertTrue(answered(g.answerExplicit(scope())))
    }

    @Test fun `approving the rate-limit card resets the counter`() {
        val g = grants()
        val rec = g.create(scope(), GrantSpan.HOUR, turnKey = null, origin = "card")
        repeat(3) { g.use(rec.id) }
        assertTrue(g.answerExplicit(scope()) is GrantAnswer.RateLimited)
        g.resetSends(rec.id)
        assertTrue(answered(g.answerExplicit(scope())))
    }

    @Test fun `taps are not rate limited, only sends`() {
        val g = grants()
        val rec = g.create(scope(action = "TAP"), GrantSpan.HOUR, turnKey = null, origin = "card")
        repeat(6) {
            assertTrue(answered(g.answerExplicit(scope(action = "TAP"))))
            assertTrue(g.use(rec.id))
        }
    }

    @Test fun `a new recipient under an hour send grant still gets a card`() {
        val g = grants()
        val r1 = ApprovalGrants.fingerprint("+90 555 111 22 33")
        val r2 = ApprovalGrants.fingerprint("+90 555 999 88 77")
        val rec = g.create(scope(target = r1), GrantSpan.HOUR, turnKey = null, origin = "card")
        assertTrue(answered(g.answerExplicit(scope(target = r1))))
        assertTrue(g.answerExplicit(scope(target = r2)) is GrantAnswer.NewRecipient)
        // Approving that card with the hour scope again marks the recipient as known under the grant.
        val again = g.create(scope(target = r2), GrantSpan.HOUR, turnKey = null, origin = "card again")
        assertEquals(rec.id, again.id)
        assertTrue(answered(g.answerExplicit(scope(target = r2))))
    }

    @Test fun `an unverified recipient is not held by the new-recipient rule`() {
        val g = grants()
        g.create(scope(), GrantSpan.HOUR, turnKey = null, origin = "card")
        assertTrue(answered(g.answerExplicit(scope())))
    }

    @Test fun `revoking stops the grant at once and audits REVOKE`() {
        val g = grants()
        val rec = g.create(scope(), GrantSpan.HOUR, turnKey = null, origin = "card")
        assertTrue(answered(g.answerExplicit(scope())))
        assertTrue(g.revoke(rec.id))
        assertFalse(g.isLive(rec.id))
        assertFalse(answered(g.answerExplicit(scope())))
        assertTrue(auditLines.any { it.contains("action=REVOKE") })
        assertFalse(g.revoke(rec.id))
    }

    @Test fun `revoke all clears every grant`() {
        val g = grants()
        g.create(scope(), GrantSpan.HOUR, turnKey = null, origin = "card")
        g.create(scope(target = "fp1"), GrantSpan.ALWAYS, turnKey = null, origin = "card")
        g.revokeAll()
        assertTrue(g.live().isEmpty())
    }

    @Test fun `audit lines carry the masked recipient, never the raw number`() {
        val g = grants()
        val raw = "+90 555 123 45 42"
        val auditedTarget =
            TaskCalls.ApprovalScope.Target(
                ApprovalGrants.fingerprint(raw),
                ApprovalGrants.maskTarget(raw),
                null,
            )
        val auditedScope =
            TaskCalls.ApprovalScope(
                "screen_type",
                "com.whatsapp",
                "WhatsApp",
                TaskCalls.ApprovalScope.Kind.SCREEN,
                "SEND",
                auditedTarget,
            )
        val rec = g.create(auditedScope, GrantSpan.ALWAYS, turnKey = null, origin = "card")
        g.use(rec.id)
        val joined = auditLines.joinToString("\n")
        assertTrue(joined.contains("+90 5** *** 42"))
        assertFalse(joined.contains("555 123"))
        assertTrue(auditLines.any { it.contains("action=CREATE") && it.contains("span=ALWAYS") })
        assertTrue(auditLines.any { it.contains("action=USE") })
    }

    @Test fun `hour and always grants survive a reload, task grants do not persist`() {
        val g = grants()
        val r1 = ApprovalGrants.fingerprint("+90 555 111 22 33")
        g.create(scope(target = r1), GrantSpan.HOUR, turnKey = null, origin = "card")
        g.create(scope(tool = "notif_reply", target = r1), GrantSpan.ALWAYS, turnKey = null, origin = "card")
        g.create(scope(), GrantSpan.TASK, turnKey = "turn:3", origin = "card")
        val restored =
            ApprovalGrants(
                wall = { wall },
                elapsed = { elapsed },
                audit = { auditLines += it },
                restored = ApprovalGrants.decodePersisted(ApprovalGrants.encodePersisted(g.live())),
            )
        assertTrue(answered(restored.answerExplicit(scope(target = r1))))
        assertTrue(answered(restored.answerExplicit(scope(tool = "notif_reply", target = r1))))
        assertFalse(answered(restored.answerTask(scope(), "turn:3")))
    }

    @Test fun `dropping stale turn grants keeps task grants and the current turn`() {
        val g = grants()
        g.create(scope(), GrantSpan.TASK, turnKey = "turn:1", origin = "card")
        g.create(scope(), GrantSpan.TASK, turnKey = "turn:2", origin = "card")
        g.create(scope(), GrantSpan.TASK, turnKey = "task:job", origin = "card")
        g.dropStaleTurnGrants(currentGeneration = 2L)
        assertTrue(answered(g.answerTask(scope(), "turn:2")))
        assertTrue(answered(g.answerTask(scope(), "task:job")))
        assertFalse(answered(g.answerTask(scope(), "turn:1")))
    }

    @Test fun `dropping stale turn grants for one chat keeps the other chat's grants`() {
        val g = grants()
        g.create(scope(), GrantSpan.TASK, turnKey = "turn:a:1", origin = "card")
        g.create(scope(), GrantSpan.TASK, turnKey = "turn:a:3", origin = "card")
        g.create(scope(), GrantSpan.TASK, turnKey = "turn:b:2", origin = "card")
        g.create(scope(), GrantSpan.TASK, turnKey = "task:job", origin = "card")
        g.dropStaleTurnGrants(sessionId = "a", currentGeneration = 3L)
        assertFalse(answered(g.answerTask(scope(), "turn:a:1")))
        assertTrue(answered(g.answerTask(scope(), "turn:a:3")))
        assertTrue(answered(g.answerTask(scope(), "turn:b:2")))
        assertTrue(answered(g.answerTask(scope(), "task:job")))
    }

    @Test fun `fingerprints ignore formatting but not the number`() {
        assertEquals(
            ApprovalGrants.fingerprint("+90 555 123 45 42"),
            ApprovalGrants.fingerprint("05551234542"),
        )
        assertFalse(
            ApprovalGrants.fingerprint("+90 555 123 45 42") == ApprovalGrants.fingerprint("+90 555 123 45 43"),
        )
        assertEquals("+90 5** *** 42", ApprovalGrants.maskTarget("+90 555 123 45 42"))
    }

    private fun persistedHour(): GrantRecord {
        val other = grants()
        other.create(scope(), GrantSpan.HOUR, turnKey = null, origin = "card")
        return other.live().single()
    }

    @Test fun `merged grants keep task grants and take persisted spans from storage`() {
        val task =
            grants().create(scope(), GrantSpan.TASK, turnKey = "turn:9", origin = "card")
        val hour = persistedHour()
        val merged = ApprovalGrants.mergedGrants(listOf(task), listOf(hour))
        assertEquals(listOf(task, hour), merged)
    }

    @Test fun `merged grants drop a persisted grant revoked in storage`() {
        val merged = ApprovalGrants.mergedGrants(listOf(persistedHour()), emptyList())
        assertTrue(merged.isEmpty())
    }

    @Test fun `merged grants ignore task spans on the persisted side`() {
        val task =
            grants().create(scope(), GrantSpan.TASK, turnKey = "turn:9", origin = "card")
        assertTrue(ApprovalGrants.mergedGrants(emptyList(), listOf(task)).isEmpty())
    }

    @Test fun `a book restored from merged grants answers the persisted hour grant`() {
        val restored =
            ApprovalGrants(
                wall = { wall },
                elapsed = { elapsed },
                audit = { auditLines += it },
                restored = ApprovalGrants.mergedGrants(emptyList(), listOf(persistedHour())),
            )
        assertTrue(answered(restored.answerExplicit(scope())))
    }

    @Test fun `a tap hour grant covers taps and typing in the same app, then expires`() {
        val g = grants()
        g.create(scope(tool = "screen_tap", action = "TAP"), GrantSpan.HOUR, turnKey = null, origin = "card")
        // Typing without submit is a TAP action in the same app: the hour grant covers it.
        assertTrue(answered(g.answerExplicit(scope(tool = "screen_type", action = "TAP"))))
        assertFalse(answered(g.answerExplicit(scope(tool = "screen_type", action = "TAP", pkg = "org.telegram"))))
        wall += ApprovalGrants.HOUR_MS
        assertFalse(answered(g.answerExplicit(scope(tool = "screen_type", action = "TAP"))))
    }

    @Test fun `a book restored from merged grants sweeps an expired persisted grant`() {
        val rec = persistedHour()
        wall += ApprovalGrants.HOUR_MS
        val restored =
            ApprovalGrants(
                wall = { wall },
                elapsed = { elapsed },
                audit = { auditLines += it },
                restored = ApprovalGrants.mergedGrants(emptyList(), listOf(rec)),
            )
        assertTrue(restored.live().isEmpty())
        assertTrue(auditLines.any { it.contains("action=EXPIRE") })
    }

    // G-1: revocation is fail-closed. A stale persisted snapshot (taken before the revoke, or
    // still on disk because the revoke persist failed) must never bring the grant back.

    @Test fun `a revoked grant is not resurrected from a stale persisted snapshot`() {
        val g = grants()
        val rec = g.create(scope(), GrantSpan.HOUR, turnKey = null, origin = "card")
        val staleSnapshot = ApprovalGrants.decodePersisted(ApprovalGrants.encodePersisted(g.live()))
        assertTrue(g.revoke(rec.id))
        val merged = ApprovalGrants.mergedGrants(g.live(), staleSnapshot, g.revokedIds)
        assertTrue(merged.isEmpty())
        // The tombstones carry into a book restored from the merge: re-reading the same stale
        // snapshot again still yields nothing.
        val restored =
            ApprovalGrants(
                wall = { wall },
                elapsed = { elapsed },
                audit = { auditLines += it },
                restored = merged,
                restoredRevocations = g.revokedIds,
            )
        assertTrue(ApprovalGrants.mergedGrants(restored.live(), staleSnapshot, restored.revokedIds).isEmpty())
        assertFalse(answered(restored.answerExplicit(scope())))
    }

    @Test fun `a revoke whose persist throws still tombstones the grant`() {
        var failWrites = false
        val book =
            ApprovalGrants(
                wall = { wall },
                elapsed = { elapsed },
                audit = { auditLines += it },
                onChange = { if (failWrites) throw IOException("disk full") },
            )
        val rec = book.create(scope(), GrantSpan.HOUR, turnKey = null, origin = "card")
        failWrites = true
        try {
            book.revoke(rec.id)
            fail("expected the failing writer to surface")
        } catch (expected: IOException) {
            assertEquals("disk full", expected.message)
        }
        failWrites = false
        assertFalse(book.isLive(rec.id))
        assertTrue(book.revokedIds.contains(rec.id))
        assertTrue(ApprovalGrants.mergedGrants(book.live(), listOf(rec), book.revokedIds).isEmpty())
    }

    @Test fun `an expired grant never comes back from a stale snapshot`() {
        val g = grants()
        val rec = g.create(scope(), GrantSpan.HOUR, turnKey = null, origin = "card")
        wall += ApprovalGrants.HOUR_MS
        assertTrue(g.live().isEmpty())
        assertTrue(g.revokedIds.contains(rec.id))
        assertTrue(ApprovalGrants.mergedGrants(g.live(), listOf(rec), g.revokedIds).isEmpty())
    }

    @Test fun `revoke all tombstones every grant against a stale snapshot`() {
        val g = grants()
        val r1 = ApprovalGrants.fingerprint("+90 555 111 22 33")
        val hour = g.create(scope(target = r1), GrantSpan.HOUR, turnKey = null, origin = "card")
        val always =
            g.create(scope(tool = "notif_reply", target = r1), GrantSpan.ALWAYS, turnKey = null, origin = "card")
        g.revokeAll()
        assertEquals(setOf(hour.id, always.id), g.revokedIds)
        assertTrue(ApprovalGrants.mergedGrants(g.live(), listOf(hour, always), g.revokedIds).isEmpty())
    }
}
