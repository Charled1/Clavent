package dev.clavent.chat

import dev.clavent.R
import dev.clavent.engine.EngineUpdate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** P0-06: the silence watchdog of the chat's dsh branch, against the scripted engine of [ChatDshRunTest]. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatDshRunSilenceTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val engine = FakeDshEngine(scope)
    private val events = CopyOnWriteArrayList<StreamEvent>()
    private val notices = CopyOnWriteArrayList<Int>()
    private val failures = CopyOnWriteArrayList<Throwable>()

    @Volatile var interruptedCount = 0
    private val sink =
        object : ChatDshRun.Sink {
            override fun event(e: StreamEvent) {
                events += e
            }

            override fun notice(
                res: Int,
                isError: Boolean,
            ) {
                notices += res
            }

            override fun failed(e: Throwable) {
                failures += e
            }

            override fun interrupted() {
                interruptedCount++
            }

            override fun continuePrompt() = "CONTINUE"
        }

    @After fun tearDown() {
        engine.gens.forEach { it.die() }
        scope.cancel()
    }

    private fun waitFor(
        what: String,
        ms: Long = 15_000,
        cond: () -> Boolean,
    ) {
        val end = System.currentTimeMillis() + ms
        while (!cond()) {
            check(System.currentTimeMillis() < end) {
                "timed out waiting for $what; events=$events notices=$notices failures=$failures"
            }
            Thread.sleep(10)
        }
    }

    /**
     * Virtual-time [waitFor]: drains due test-scheduler tasks (the chat's collector, deliveries and
     * watchdog live on it), then polls the condition — the real pipe/engine threads still need wall
     * time to deliver, but the silence clock does not move while waiting, however long they take.
     */
    private fun TestScope.pumpUntil(
        what: String,
        cond: () -> Boolean,
    ) {
        val end = System.currentTimeMillis() + 15_000
        while (true) {
            runCurrent()
            if (cond()) {
                runCurrent()
                return
            }
            check(System.currentTimeMillis() < end) {
                "timed out waiting for $what; events=$events notices=$notices failures=$failures"
            }
            Thread.sleep(2)
        }
    }

    private fun fixture(name: String): List<String> =
        checkNotNull(javaClass.classLoader!!.getResourceAsStream("dsh/$name.jsonl"))
            .bufferedReader()
            .readLines()
            .filter { it.isNotBlank() }

    private fun Gen.prompts() = frames.filter { it["method"]!!.jsonPrimitive.content == "session/prompt" }

    private fun promptText(f: JsonObject) =
        f["params"]!!.jsonObject["contentBlocks"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content

    private fun eventLine(
        type: String,
        data: String,
    ) = """{"jsonrpc":"2.0","method":"session.event","params":{"sessionId":"rec-basic",""" +
        """"event":{"type":"$type","seq":99,"time":1,"data":$data}}}"""

    /** P0-06: output was produced, then the turn went silent — it must not hang forever. The turn parks
     * (partial reply kept, Continue / Send again offered) instead of staying busy with no way out. */
    @Test fun silenceAfterOutputParksTheTurnAndContinueResumesIt() {
        val loggedId = "e3227dc3-95fc-460b-8f9e-c738c687f43a"
        engine.messageIds = { loggedId }
        val r =
            ChatDshRun(engine, scope, null, sink, newSessionId = { "rec-basic" }, silenceMs = 500)
        r.send("[case:basic] Say hi.", emptyList())
        waitFor("prompt") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val gen = engine.gens.single()
        fixture("turn-basic").take(10).forEach(gen::send) // through assistant/message: output produced
        waitFor("partial text") { events.any { it is StreamEvent.Text } }
        waitFor("logged") { r.pendingCount() == 0 }
        // Engine bookkeeping chatter is not activity and must not hold the timer off.
        repeat(6) {
            gen.send(fixture("turn-basic")[8]) // session/title
            Thread.sleep(150)
        }
        waitFor("parked by the silence watchdog") { r.isParked() }
        waitFor("interrupted callback") { interruptedCount == 1 }
        assertTrue(R.string.engine_turn_silent in notices)
        assertEquals(1, interruptedCount)
        assertTrue("the partial reply is kept", events.any { it is StreamEvent.Text })
        assertTrue("no Done: the turn is parked, not finished", events.none { it is StreamEvent.Done })
        assertTrue("the silent engine is stopped", gen.dead)
        assertFalse(r.busy)
        assertEquals("rec-basic", r.sessionId)

        assertTrue(r.continueTurn())
        waitFor("continue prompt") { engine.gens.size == 2 && engine.gens[1].prompts().isNotEmpty() }
        assertEquals(
            "the logged prompt is not replayed",
            listOf("CONTINUE"),
            engine.gens[1].prompts().map(::promptText),
        )
        engine.gens[1].send(fixture("turn-basic")[12]) // turn/end
        waitFor("done") { events.any { it is StreamEvent.Done } }
        assertFalse(r.busy)
    }

    /** The first output can overtake the prompt's own answer; the no-reply timer must not take the turn back then. */
    @Test fun outputBeforeThePromptIsAnsweredStillStartsTheSilenceTimer() {
        engine.messageIds = {
            fixture("turn-basic").take(10).forEach(engine.gens.single()::send)
            waitFor("text before the answer") { events.any { it is StreamEvent.Text } }
            "e3227dc3-95fc-460b-8f9e-c738c687f43a"
        }
        val r = ChatDshRun(engine, scope, null, sink, newSessionId = { "rec-basic" }, silenceMs = 500)
        r.send("[case:basic] Say hi.", emptyList())
        waitFor("parked by the silence watchdog", ms = 5_000) { r.isParked() }
        waitFor("the notice") { R.string.engine_turn_silent in notices }
    }

    /**
     * P0-06: each step/model event re-arms the silence timer, so a working turn is never cut.
     *
     * Virtual time: the chat runs on the test scheduler, so its 600 ms silence timer only fires when
     * this test advances the clock past a deadline that was armed on that same clock. The fake engine
     * keeps real threads (pipes, peer reader) in its own scope; [pumpUntil] lets them deliver while
     * the virtual clock stays frozen, and a relay observer proves each heartbeat reached the chat's
     * upstream before the clock moves again — a delayed real thread can no longer eat the margin
     * between the 250 ms steps and one 600 ms window (1250 ms total spans two windows).
     */
    @Test fun activityEventsResetTheSilenceTimer() {
        runTest {
            val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val useEngine = FakeDshEngine(engineScope)
            val relayHeartbeats = AtomicInteger(0)
            try {
                val r =
                    ChatDshRun(
                        useEngine,
                        backgroundScope,
                        null,
                        sink,
                        newSessionId = { "rec-basic" },
                        silenceMs = 600,
                    )
                // Registered after the chat's collector (started in its constructor): when the
                // relay emits, the chat's collector is enqueued on the test scheduler before this
                // counter moves, so pumpUntil's runCurrent() has processed the heartbeat (re-armed
                // the timer at the frozen virtual time) before the clock advances again.
                engineScope.launch(start = CoroutineStart.UNDISPATCHED) {
                    useEngine.updates.collect { u ->
                        if (u is EngineUpdate.Event &&
                            (u.event["type"] as? JsonPrimitive)?.contentOrNull == "step/end"
                        ) {
                            relayHeartbeats.incrementAndGet()
                        }
                    }
                }
                r.send("[case:basic] Say hi.", emptyList())
                pumpUntil("prompt") { useEngine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
                val gen = useEngine.gens.single()
                fixture("turn-basic").take(10).forEach(gen::send) // through assistant/message
                pumpUntil("text") { events.any { it is StreamEvent.Text } }
                // The sink sees the text only after onActivity armed the silence timer (virtual t=0).
                repeat(5) { i ->
                    advanceTimeBy(250)
                    runCurrent()
                    gen.send(fixture("turn-basic")[10]) // step/end: the step finished, the next should follow
                    pumpUntil("heartbeat ${i + 1} relayed") { relayHeartbeats.get() > i }
                }
                assertFalse("steady step events keep the turn alive past one silence window", r.isParked())
                assertTrue(r.busy)
                assertFalse(gen.dead)
                gen.send(fixture("turn-basic")[12]) // turn/end
                pumpUntil("done") { events.any { it is StreamEvent.Done } }
                assertFalse(events.filterIsInstance<StreamEvent.Done>().single().isError)
            } finally {
                useEngine.gens.forEach { it.die() }
                engineScope.cancel()
            }
        }
    }

    /** P0-06: while a tool call is open the timer pauses (a long tool, an approval inside it, or a
     * user question are legitimate waits); the result re-arms it, and silence after that parks. */
    @Test fun openToolCallPausesTheSilenceTimerUntilItsResult() {
        engine.messageIds = { "e3227dc3-95fc-460b-8f9e-c738c687f43a" }
        val r =
            ChatDshRun(engine, scope, null, sink, newSessionId = { "rec-basic" }, silenceMs = 500)
        r.send("[case:basic] Say hi.", emptyList())
        waitFor("prompt") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val gen = engine.gens.single()
        fixture("turn-basic").take(10).forEach(gen::send) // through assistant/message
        waitFor("text") { events.any { it is StreamEvent.Text } }
        gen.send(
            eventLine(
                "tool/call",
                """{"callId":"call-1","name":"mcp__phone__screen_tap","arguments":"{\"node\":\"n3\"}"}""",
            ),
        )
        waitFor("tool use") { events.any { it is StreamEvent.ToolUse } }
        Thread.sleep(1200)
        assertFalse("an open tool call pauses the timer", r.isParked())
        assertTrue(r.busy)
        assertFalse(gen.dead)

        gen.send(
            eventLine(
                "tool/result",
                """{"message":{"toolCallId":"call-1","content":[{"type":"text","text":"ok"}],"isError":false}}""",
            ),
        )
        waitFor("parked after the result") { r.isParked() }
        waitFor("interrupted callback") { interruptedCount == 1 }
        assertTrue(R.string.engine_turn_silent in notices)
        assertEquals(1, interruptedCount)
    }

    /** P0-06: an approval card waiting for the user pauses the timer however long it takes; the
     * decision re-arms it. */
    @Test fun approvalWaitingPausesTheSilenceTimerUntilDecided() {
        val r =
            ChatDshRun(engine, scope, null, sink, newSessionId = { "rec-basic" }, silenceMs = 500)
        r.send("[case:basic] Say hi.", emptyList())
        waitFor("prompt") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val gen = engine.gens.single()
        fixture("turn-basic").take(10).forEach(gen::send) // through assistant/message
        waitFor("text") { events.any { it is StreamEvent.Text } }
        gen.send(eventLine("approval/asked", """{"id":"approval-1","toolName":"bash","callId":"call-1"}"""))
        Thread.sleep(1200)
        assertFalse("a card waiting for the user pauses the timer", r.isParked())
        assertTrue(r.busy)
        assertFalse(gen.dead)

        gen.send(eventLine("approval/decided", """{"id":"approval-1","outcome":"allowed-once"}"""))
        waitFor("parked after the decision") { r.isParked() }
        waitFor("interrupted callback") { interruptedCount == 1 }
        assertTrue(R.string.engine_turn_silent in notices)
        assertEquals(1, interruptedCount)
    }
}
