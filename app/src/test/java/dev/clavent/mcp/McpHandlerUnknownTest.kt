package dev.clavent.mcp

import dev.clavent.policy.Approvals
import dev.clavent.policy.PolicyEngine
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Audit C.11: a side effect cut off mid-run is UNKNOWN, and its exact repeat is asked first. */
class McpHandlerUnknownTest {
    private val approvals = FakeApprovals()
    private val ledger = UnknownLedger()
    private val args: JsonObject = Json.parseToJsonElement("""{"node":"n3"}""").jsonObject
    private val other: JsonObject = Json.parseToJsonElement("""{"node":"n4"}""").jsonObject

    private fun handler(
        vararg tools: PhoneTool,
        grantIsLive: (TaskCalls.Grant?) -> Boolean = { it == null || it.isLive() },
        fake: Approvals = approvals,
    ) = McpHandler(tools.toList(), PolicyEngine(FakeGuard(), fake), grantIsLive, ledger = ledger)

    @Test
    fun `write tool exception is unknown`() {
        val r = runBlocking { handler(Tool("w", Risk.WRITE) { error("boom") }).call("w", args) }
        assertEquals(Effect.UNKNOWN, r.effect)
        assertTrue(ledger.contains("chat", "w", args))
    }

    @Test
    fun `read tool exception stays failed`() {
        val r = runBlocking { handler(Tool("r", Risk.READ) { error("boom") }).call("r", args) }
        assertEquals(Effect.FAILED, r.effect)
    }

    @Test
    fun `argument error stays failed`() {
        val r = runBlocking { handler(Tool("w", Risk.WRITE) { throw ToolArgumentException("bad") }).call("w", args) }
        assertEquals(Effect.FAILED, r.effect)
        assertFalse(ledger.contains("chat", "w", args))
    }

    @Test
    fun `grant dying mid-run is unknown`() {
        var checks = 0
        val h = handler(Tool("w", Risk.WRITE), grantIsLive = { checks++ == 0 })
        val r = runBlocking { withContext(TaskCalls.Grant("t1", setOf("w"))) { h.call("w", args) } }
        assertEquals(Effect.UNKNOWN, r.effect)
        assertTrue(ledger.contains("t1", "w", args))
    }

    @Test
    fun `cancel mid-run records unknown`() {
        val started = CompletableDeferred<Unit>()
        val never = CompletableDeferred<Unit>()
        val h =
            handler(
                Tool("w", Risk.WRITE) {
                    started.complete(Unit)
                    never.await()
                },
            )
        runBlocking {
            val job = launch { h.call("w", args) }
            started.await()
            job.cancel()
            job.join()
        }
        assertTrue(ledger.contains("chat", "w", args))
    }

    @Test
    fun `repeat of unknown asks and declined fails`() {
        var runs = 0
        // Policy asks first (F5, ADR-0065): there the user says yes; the repeat warning card is declined.
        val scripted =
            object : Approvals {
                val asked = mutableListOf<String>()

                override suspend fun request(
                    tool: String,
                    title: String,
                    detail: String,
                ): Boolean {
                    asked += "$tool:$title"
                    return asked.size == 1
                }
            }
        val h = handler(Tool("w", Risk.WRITE) { runs++ }, fake = scripted)
        ledger.record("chat", "w", args)
        val r = runBlocking { h.call("w", args) }
        assertEquals(Effect.FAILED, r.effect)
        assertEquals(2, scripted.asked.size)
        assertEquals(0, runs)
    }

    @Test
    fun `repeat approved runs and clears`() {
        var runs = 0
        val h = handler(Tool("w", Risk.WRITE) { runs++ })
        ledger.record("chat", "w", args)
        val r = runBlocking { h.call("w", args) }
        assertEquals(Effect.CHANGED, r.effect)
        assertEquals(1, runs)
        assertFalse(ledger.contains("chat", "w", args))
    }

    @Test
    fun `repeat inside a task needs user`() {
        val h = handler(Tool("w", Risk.WRITE))
        ledger.record("t1", "w", args)
        val r = runBlocking { withContext(TaskCalls.Grant("t1", setOf("w"))) { h.call("w", args) } }
        assertEquals(Effect.NEEDS_USER, r.effect)
        // The F5 policy card is the only ask; the repeat check itself never asks inside a task.
        assertEquals(1, approvals.asked.size)
        assertTrue(approvals.asked.none { it.contains("Repeat?") })
    }

    @Test
    fun `different args do not ask`() {
        val h = handler(Tool("w", Risk.WRITE))
        ledger.record("chat", "w", args)
        val r = runBlocking { h.call("w", other) }
        assertEquals(Effect.CHANGED, r.effect)
        // Only the F5 policy card; different args are no repeat, so there is no repeat card.
        assertEquals(1, approvals.asked.size)
        assertTrue(approvals.asked.none { it.contains("Repeat?") })
    }

    @Test
    fun contradictedChangeCannotReportSuccessOrRepeatSilently() {
        val tool = Tool("w", Risk.WRITE, Verification.CONTRADICTED)
        val r = runBlocking { handler(tool).call("w", args) }
        assertEquals(Effect.UNKNOWN, r.effect)
        assertEquals(Verification.CONTRADICTED, r.verification)
        assertFalse(r.text.contains("ran"))
        assertTrue(ledger.contains("chat", "w", args))
        assertEquals(1, claimCounts(listOf("effect: UNKNOWN, verification: CONTRADICTED")).contradicted)
    }

    @Test
    fun missingEvidenceIsExplicitAndConfirmedChangesStayIntact() {
        val unverified = runBlocking { handler(Tool("w", Risk.WRITE, Verification.UNVERIFIED)).call("w", args) }
        assertTrue(unverified.text.contains("unverified"))
        val verified = runBlocking { handler(Tool("w", Risk.WRITE, Verification.VERIFIED)).call("w", args) }
        assertEquals(Effect.CHANGED, verified.effect)
        assertTrue(verified.text.startsWith("ran"))
    }

    @Test fun unverifiedWriteRepeatsOnlyAfterAReadAndNeverAsksTheUser() =
        runBlocking {
            var calls = 0
            val h =
                handler(
                    Tool("w", Risk.WRITE, Verification.UNVERIFIED) { calls++ },
                    Tool("r", Risk.READ),
                    Tool("broken", Risk.READ) { error("offline") },
                )
            withContext(TaskCalls.Grant("task", setOf("w", "r", "broken"))) {
                assertEquals(Effect.CHANGED, h.call("w", args).effect)
                h.call("broken", args)
                repeat(3) {
                    val again = h.call("w", args)
                    assertEquals(Effect.FAILED, again.effect)
                    assertTrue(again.text, again.text.contains("Read the current state first"))
                }
                assertEquals(1, calls)
                h.call("r", args)
                assertEquals(Effect.CHANGED, h.call("w", args).effect)
            }
            assertEquals(2, calls)
            assertTrue(approvals.asked.none { it.contains("Repeat?") })
        }

    @Test fun unrelatedReadsDoNotUnlockOtherActionsAndHintsRespectTheGrant() =
        runBlocking {
            val h =
                handler(
                    Tool("calendar_add", Risk.WRITE, Verification.UNVERIFIED),
                    Tool("budget_add", Risk.WRITE, Verification.UNVERIFIED),
                    Tool("calendar_events", Risk.READ),
                    Tool("budget_status", Risk.READ),
                    Tool("device_info", Risk.READ),
                )
            val allowed = setOf("calendar_add", "budget_add", "calendar_events", "device_info")
            withContext(TaskCalls.Grant("one", allowed)) {
                val first = h.call("calendar_add", args)
                h.call("budget_add", args)
                h.call("device_info", args)
                assertEquals(Effect.FAILED, h.call("calendar_add", args).effect)
                assertTrue(first.text.contains("calendar_events"))
                h.call("calendar_events", args)
                assertEquals(Effect.CHANGED, h.call("calendar_add", args).effect)
                val blocked = h.call("budget_add", args)
                assertEquals(Effect.FAILED, blocked.effect)
                assertFalse(blocked.text.contains("budget_status"))
            }
        }

    @Test fun aReadAlreadyInFlightCannotClearANewerWrite() =
        runBlocking {
            val entered = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val h =
                handler(
                    Tool("calendar_add", Risk.WRITE, Verification.UNVERIFIED),
                    Tool("calendar_events", Risk.READ) {
                        entered.complete(Unit)
                        finish.await()
                    },
                )
            withContext(TaskCalls.Grant("one", setOf("calendar_add", "calendar_events"))) {
                val read = launch { h.call("calendar_events", args) }
                try {
                    withTimeout(3000) { entered.await() }
                    h.call("calendar_add", args)
                } finally {
                    finish.complete(Unit)
                    read.join()
                }
                assertEquals(Effect.FAILED, h.call("calendar_add", args).effect)
                h.call("calendar_events", args)
                assertEquals(Effect.CHANGED, h.call("calendar_add", args).effect)
            }
        }

    @Test fun onlyUsableEvidenceCountsAsAnObservation() {
        for (effect in Effect.entries) {
            assertEquals(effect == Effect.NO_CHANGE, ToolResult("data", effect).isObservation())
        }
        assertFalse(ToolResult("  ", Effect.NO_CHANGE).isObservation())
        assertFalse(ToolResult("data", Effect.NO_CHANGE, verification = Verification.UNVERIFIED).isObservation())
        assertFalse(ToolResult("data", Effect.NO_CHANGE, verification = Verification.CONTRADICTED).isObservation())
        assertTrue(ToolResult("", Effect.NO_CHANGE, ImageContent("image/png", "image")).isObservation())
    }

    /** The engine's self-check (ADR-0082) learns from tools/list which reads can see an action. */
    @Test fun anActionNamesTheReadsThatCanCheckIt() =
        runBlocking {
            val h = handler(Tool("calendar_add", Risk.WRITE), Tool("calendar_events", Risk.READ), Tool("other_read", Risk.READ))
            val request = Json.parseToJsonElement("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""")
            val tools = h.handle(request)!!.jsonObject["result"]!!.jsonObject["tools"]!!.jsonArray.map { it.jsonObject }

            fun checks(name: String): List<String>? {
                val meta = tools.first { it["name"]!!.jsonPrimitive.content == name }["_meta"]!!.jsonObject
                return meta["checks"]?.jsonArray?.map { it.jsonPrimitive.content }
            }
            assertEquals(listOf("calendar_events"), checks("calendar_add"))
            assertEquals("a read needs no check", null, checks("calendar_events"))
        }

    @Test fun aReadInOneTaskDoesNotReleaseAnother() =
        runBlocking {
            var calls = 0
            val h = handler(Tool("w", Risk.WRITE, Verification.UNVERIFIED) { calls++ }, Tool("r", Risk.READ))
            withContext(TaskCalls.Grant("one", setOf("w"))) { h.call("w", args) }
            withContext(TaskCalls.Grant("two", setOf("r"))) { h.call("r", args) }
            withContext(TaskCalls.Grant("one", setOf("w"))) { assertEquals(Effect.FAILED, h.call("w", args).effect) }
            assertEquals(1, calls)
        }

    @Test fun concurrentDuplicateIsNotExecutedAndReservationIsReleased() =
        runBlocking {
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            var calls = 0
            val h =
                handler(
                    Tool("w", Risk.WRITE) {
                        calls++
                        started.complete(Unit)
                        finish.await()
                    },
                )
            withContext(TaskCalls.Grant("run", setOf("w"))) {
                val first = launch { h.call("w", args) }
                try {
                    withTimeout(3000) { started.await() }
                    assertEquals(Effect.FAILED, withTimeout(3000) { h.call("w", args) }.effect)
                    assertEquals(1, calls)
                } finally {
                    finish.complete(Unit)
                    first.join()
                }
                assertEquals(Effect.CHANGED, h.call("w", args).effect)
                assertEquals(2, calls)
            }
        }

    @Test fun badArgumentsDoNotLoopOrBlockACorrectionOrNextTurn() =
        runBlocking {
            val turns = ChatTurns()
            var calls = 0
            val tool =
                Tool("r", Risk.READ) {
                    calls++
                    throw ToolArgumentException("bad")
                }
            val h = McpHandler(listOf(tool), testPolicy(), chatTurns = turns)
            withContext(TaskCalls.ChatTurn(turns.begin("s"), "s")) {
                repeat(2) { h.call("r", args) }
                assertTrue(h.call("r", args).text.contains("did not run"))
                assertEquals(2, calls)
                h.call("r", other)
                assertEquals(3, calls)
            }
            withContext(TaskCalls.ChatTurn(turns.begin("s"), "s")) { h.call("r", args) }
            assertEquals(4, calls)
        }

    @Test fun badToolNameOffersOnlyGrantedReadTools() =
        runBlocking {
            val h = handler(Tool("mail_list", Risk.READ), Tool("mail_find", Risk.READ), Tool("mail_send", Risk.WRITE))
            val hint =
                withContext(TaskCalls.Grant("run", setOf("mail_list", "mail_send"))) {
                    h.call("mail_get", args).text
                }
            assertTrue(hint.contains("mail_list"))
            assertFalse(hint.contains("mail_find"))
            assertFalse(hint.contains("mail_send"))
        }

    @Test fun nonObjectArgumentsNeverBecomeAnEmptyWrite() =
        runBlocking {
            var calls = 0
            val h = handler(Tool("w", Risk.WRITE) { calls++ })
            val request = Json.parseToJsonElement("""{"id":1,"method":"tools/call","params":{"name":"w","arguments":[]}}""")
            assertTrue(h.handle(request)!!.jsonObject.containsKey("error"))
            assertEquals(0, calls)
        }

    @Test fun aFailedLookupMayRunAgainAfterSomethingChanged() =
        runBlocking {
            var finds = 0
            val h =
                handler(
                    Tool("find", Risk.READ) {
                        finds++
                        throw ToolArgumentException("not there")
                    },
                    Tool("scroll", Risk.WRITE),
                )
            withContext(TaskCalls.Grant("run", setOf("find", "scroll"))) {
                repeat(4) {
                    h.call("find", args)
                    h.call("scroll", args)
                }
                assertEquals(4, finds)
                repeat(3) { h.call("find", args) }
                assertEquals(6, finds)
            }
        }

    @Test fun cooldownIsBoundedAndRejectedAttemptsDoNotExtendIt() =
        runBlocking {
            var now = 1L
            var calls = 0
            val gate = CallAttempts { now }
            val tool = Tool("r", Risk.READ)

            suspend fun attempt() =
                gate.run("s", tool, args) {
                    calls++
                    CallOutcome(ToolResult("bad", Effect.FAILED), false)
                }
            repeat(2) { attempt() }
            now += 29_999L
            attempt()
            assertEquals(2, calls)
            now++
            attempt()
            assertEquals(3, calls)
        }

    @get:Rule val temp = TemporaryFolder()

    private fun restarted(tool: PhoneTool) = McpHandler(listOf(tool), PolicyEngine(FakeGuard(), approvals), pendingWrites = PendingWrites(temp.root))

    @Test fun lostWriteSurvivesRestartAndNewTaskUntilExplicitApproval() =
        runBlocking {
            var calls = 0
            val write = Tool("w", Risk.WRITE) { calls++ }
            var markerPresent = false
            val interrupted =
                Tool("w", Risk.WRITE) {
                    calls++
                    val marker = temp.root.listFiles()!!.single()
                    markerPresent = marker.length() == 0L && marker.name.matches(Regex("[a-f0-9]{64}"))
                    error("lost reply")
                }
            assertEquals(Effect.UNKNOWN, restarted(interrupted).call("w", args).effect)
            assertTrue(markerPresent)
            repeat(2) { n ->
                withContext(TaskCalls.Grant("new-$n", setOf("w"))) {
                    assertEquals(Effect.NEEDS_USER, restarted(write).call("w", args).effect)
                }
            }
            assertEquals(1, calls)
            assertEquals(Effect.CHANGED, restarted(write).call("w", args).effect)
            assertTrue(approvals.alwaysAskSeen.last())
            assertEquals(2, calls)
            assertTrue(temp.root.listFiles()!!.isEmpty())
        }

    @Test fun orphanedMarkerBlocksOnlyTheExactWriteAndReadsRemainAvailable() =
        runBlocking {
            val key = UnknownLedger.key("", "w", args)
            temp.newFile(key)
            var calls = 0
            val write = Tool("w", Risk.WRITE) { calls++ }
            assertEquals(Effect.NO_CHANGE, restarted(Tool("r", Risk.READ)).call("r", args).effect)
            assertEquals(Effect.CHANGED, restarted(write).call("w", other).effect)
            withContext(TaskCalls.Grant("next", setOf("w"))) {
                assertEquals(Effect.NEEDS_USER, restarted(write).call("w", args).effect)
            }
            assertEquals(1, calls)
            assertEquals(key, temp.root.listFiles()!!.single().name)
        }

    @Test fun storageFailurePreventsExecutionAndConcurrentHandlersCannotDuplicate() =
        runBlocking {
            var calls = 0
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val write =
                Tool("w", Risk.WRITE) {
                    calls++
                    started.complete(Unit)
                    finish.await()
                }
            val bad = McpHandler(listOf(write), PolicyEngine(FakeGuard(), approvals), pendingWrites = PendingWrites(temp.newFile()))
            withTimeout(5000) {
                assertEquals(Effect.FAILED, bad.call("w", args).effect)
                val first = launch { restarted(write).call("w", args) }
                started.await()
                assertEquals(Effect.FAILED, restarted(write).call("w", args).effect)
                finish.complete(Unit)
                first.join()
            }
            assertEquals(1, calls)
        }

    private class Tool(
        override val name: String,
        override val risk: Risk,
        private val verification: Verification? = null,
        private val onExecute: suspend () -> Unit = {},
    ) : PhoneTool {
        override val description = "test\nPolicy: test."
        override val inputSchema = JsonObject(emptyMap())
        override val needsUnlock = false
        override val group = "test"

        override suspend fun execute(
            args: JsonObject,
            ctx: ToolContext,
        ): ToolResult {
            onExecute()
            return ToolResult("ran", if (risk == Risk.READ) Effect.NO_CHANGE else Effect.CHANGED, verification = verification)
        }
    }
}
