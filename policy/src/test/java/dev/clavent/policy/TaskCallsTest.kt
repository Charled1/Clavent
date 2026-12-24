package dev.clavent.policy

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskCallsTest {
    @Test fun taskPhoneMcpWithoutGrantAlwaysAsksRegardlessOfChatModes() {
        val calls = TaskCalls()
        calls.enterTask()
        try {
            assertTrue(calls.taskRunning)
            listOf("notif_read", "notif_reply", "android_shell").forEach { tool ->
                assertEquals(
                    "task phone-mcp call must not inherit chat approval modes: $tool",
                    TaskCalls.Verdict.ASK,
                    calls.verdict(tool, autoActive = true, fullActive = true, grant = null, phoneMcp = true),
                )
            }
        } finally {
            calls.exitTask()
        }
        assertFalse(calls.taskRunning)
    }

    @Test fun remoteMcpToolsAlwaysAskUnlessExplicitlyGranted() {
        val calls = TaskCalls()
        val tool = "mcp__docs__search"
        assertEquals(TaskCalls.Verdict.ASK, calls.verdict(tool, autoActive = true, fullActive = true, grant = null, phoneMcp = false))
        val grant = TaskCalls.Grant("remote-task", setOf(tool))
        assertEquals(TaskCalls.Verdict.APPROVE, calls.verdict(tool, autoActive = false, fullActive = false, grant = grant))
        assertEquals(TaskCalls.Verdict.DENY, calls.verdict("mcp__docs__delete", autoActive = true, fullActive = true, grant = grant))
    }

    @Test fun localTermuxMcpToolsAskLikeRemoteOnesUnlessExplicitlyGranted() {
        val calls = TaskCalls()
        val tool = "mcp__termux__run_python"
        assertEquals(TaskCalls.Verdict.ASK, calls.verdict(tool, autoActive = true, fullActive = true, grant = null))
        val grant = TaskCalls.Grant("local-task", setOf(tool))
        assertEquals(TaskCalls.Verdict.APPROVE, calls.verdict(tool, autoActive = false, fullActive = false, grant = grant))
        assertEquals(
            TaskCalls.Verdict.DENY,
            calls.verdict("mcp__termux__other_tool", autoActive = true, fullActive = true, grant = grant),
        )
    }

    @Test fun liveTaskGrantDecidesAllowedToolsEvenDuringTaskPhoneMcp() {
        val calls = TaskCalls()
        val grant = TaskCalls.Grant("task-live", setOf("notif_read"))
        calls.enterTask()
        try {
            assertTrue(grant.isLive())
            assertEquals(
                TaskCalls.Verdict.APPROVE,
                calls.verdict("notif_read", autoActive = true, fullActive = true, grant = grant, phoneMcp = true),
            )
            assertEquals(
                TaskCalls.Verdict.DENY,
                calls.verdict("notif_reply", autoActive = true, fullActive = true, grant = grant, phoneMcp = true),
            )
        } finally {
            calls.exitTask()
        }
    }

    @Test fun unregisterRevokesTheCapturedGrantAndHttpLookup() {
        val calls = TaskCalls()
        val grant = TaskCalls.Grant("t1", setOf("notif_read"))
        val token = calls.register(grant)
        assertSame(grant, calls.grantFor("Bearer $token"))
        assertTrue(grant.isLive())

        calls.unregister(token)

        assertFalse(grant.isLive())
        assertNull(calls.grantFor("Bearer $token"))
        assertEquals(0, calls.activeGrants())
        assertEquals(TaskCalls.Verdict.DENY, calls.verdict("notif_read", autoActive = true, fullActive = true, grant = grant))
    }

    @Test fun revocationWaitsForAnAdmittedLeaseAcrossDispatcherMigration() =
        runBlocking {
            val grant = TaskCalls.Grant("t2", setOf("notif_read"))
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val worker =
                launch(Dispatchers.Default) {
                    grant.withLease {
                        entered.complete(Unit)
                        withContext(Dispatchers.IO) { release.await() }
                    }
                }
            entered.await()
            val revoker = launch(Dispatchers.Default) { grant.revoke() }
            while (grant.isLive()) delay(1)
            assertFalse(grant.isLive())
            assertTrue("revocation must wait for the admitted call", revoker.isActive)
            release.complete(Unit)
            worker.join()
            revoker.join()
            assertNull(withContext(Dispatchers.IO) { grant.withLease { "must not run" } })
        }

    @Test fun dynamicCandidatesSeeLateForksAndCloseOnlyWhenEmpty() =
        runBlocking {
            val calls = TaskCalls()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            var current = Result.success(setOf(4242L))
            try {
                calls.enterTask()
                calls.exitTaskWhenGone(candidates = { current }, scope = scope, pollMs = 10)
                assertTrue(calls.taskRunning)
                current = Result.success(setOf(4242L, 4243L)) // survivor forked after the first poll
                delay(30)
                assertTrue(calls.taskRunning)
                current = Result.success(emptySet())
                withTimeout(5_000) { while (calls.taskRunning) delay(10) }
                assertFalse(calls.taskRunning)
            } finally {
                scope.cancel()
            }
        }

    @Test fun unknownProcessLifetimeKeepsTheWindowOpen() {
        val calls = TaskCalls()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            calls.enterTask()
            calls.exitTaskWhenGone(emptyList(), alive = { false }, scope = scope, unknown = true)
            assertTrue(calls.taskRunning)
            assertEquals(
                TaskCalls.Verdict.ASK,
                calls.verdict("notif_reply", autoActive = false, fullActive = true, grant = null, phoneMcp = true),
            )
        } finally {
            scope.cancel()
        }
    }

    @Test fun taskRunningFlowMirrorsTheWindowWithoutPolling() {
        val calls = TaskCalls()
        assertFalse(calls.taskRunningFlow.value)
        calls.enterTask()
        try {
            assertTrue(calls.taskRunningFlow.value)
            calls.enterTask()
            assertTrue(calls.taskRunningFlow.value)
        } finally {
            calls.exitTask()
            calls.exitTask()
        }
        assertFalse(calls.taskRunningFlow.value)
        calls.exitTask()
        assertFalse(calls.taskRunningFlow.value)
    }
}
