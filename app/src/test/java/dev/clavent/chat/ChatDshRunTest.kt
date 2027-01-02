package dev.clavent.chat

import dev.clavent.R
import dev.clavent.decision.DecisionStats
import dev.clavent.decision.NEEDS_TOOLS_MARKER
import dev.clavent.decision.chatOnlyMode
import dev.clavent.engine.ChatHost
import dev.clavent.engine.ClientClosedException
import dev.clavent.engine.DshClient
import dev.clavent.engine.DshEngine
import dev.clavent.engine.DshRoute
import dev.clavent.engine.EngineRelay
import dev.clavent.engine.EngineStoppedException
import dev.clavent.engine.EngineUpdate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList

/** The chat's dsh branch against a scripted engine: a real [DshClient] with one recording ChatHost per generation. */
class ChatDshRunTest {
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

    private fun run(session: String? = null) = ChatDshRun(engine, scope, session, sink, newSessionId = { "rec-basic" })

    private fun waitFor(
        what: String,
        ms: Long = 15_000,
        cond: () -> Boolean,
    ) {
        val end = System.currentTimeMillis() + ms
        while (!cond()) {
            check(System.currentTimeMillis() < end) { "timed out waiting for $what; events=$events notices=$notices failures=$failures" }
            Thread.sleep(10)
        }
    }

    private fun fixture(name: String): List<String> = checkNotNull(javaClass.classLoader!!.getResourceAsStream("dsh/$name.jsonl")).bufferedReader().readLines().filter { it.isNotBlank() }

    private fun JsonObject.method() = this["method"]!!.jsonPrimitive.content

    private fun JsonObject.params() = this["params"]!!.jsonObject

    private fun Gen.prompts() = frames.filter { it.method() == "session/prompt" }

    private fun promptText(f: JsonObject) = f.params()["contentBlocks"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content

    @Test fun dshTurnStreamsMappedEvents() {
        val r = run()
        r.send("[case:basic] Say hi.", emptyList())
        waitFor("prompt") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val gen = engine.gens.single()
        fixture("turn-basic").forEach(gen::send)
        waitFor("done") { events.any { it is StreamEvent.Done } }
        assertEquals(
            listOf(
                StreamEvent.Init("rec-basic"),
                StreamEvent.Text("Hello from the fake model."),
                StreamEvent.Done("rec-basic", false, null, null, emptyList(), 1010L),
            ),
            events.filterNot { it is StreamEvent.UserMessageId },
        )
        // D.13: the prompt's message id reaches the chat once.
        assertEquals(1, events.count { it is StreamEvent.UserMessageId })
        assertEquals(listOf("open", "session/prompt"), gen.frames.map { it.method() })
        assertFalse(r.busy)
    }

    @Test fun aModelThatNeverAnswersEndsTheTurnWithAnError() {
        // OpenCode audit P0.5: the engine took the prompt, then nothing came from the model; "Thinking…" never ended.
        val r = ChatDshRun(engine, scope, null, sink, newSessionId = { "rec-basic" }, noReplyMs = 300)
        r.send("hello", emptyList())
        waitFor("prompt") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val gen = engine.gens.single()
        fixture("turn-basic").take(8).forEach(gen::send) // engine bookkeeping and the user message, no model output
        waitFor("no-reply done") { events.any { it is StreamEvent.Done } }
        val done = events.filterIsInstance<StreamEvent.Done>().single()
        assertTrue(done.isError)
        assertEquals(R.string.chat_no_reply, done.failure)
        assertTrue("the silent engine is stopped so the next message starts clean", gen.dead)
        assertFalse(r.busy)
    }

    @Test fun modelOutputDisarmsTheNoReplyTimer() {
        // Real time: long enough that a busy computer still delivers the reply before the timer.
        val r = ChatDshRun(engine, scope, null, sink, newSessionId = { "rec-basic" }, noReplyMs = 2_000)
        r.send("[case:basic] Say hi.", emptyList())
        waitFor("prompt") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val gen = engine.gens.single()
        val lines = fixture("turn-basic")
        lines.take(10).forEach(gen::send) // through assistant/message
        waitFor("text") { events.any { it is StreamEvent.Text } }
        Thread.sleep(2_500)
        assertTrue("no timeout once the model answered", events.none { it is StreamEvent.Done })
        lines.drop(10).forEach(gen::send)
        waitFor("done") { events.any { it is StreamEvent.Done } }
        assertFalse(events.filterIsInstance<StreamEvent.Done>().single().isError)
    }

    /** G1/D5: one bad sink call must not kill the event collector for the rest of the chat. */
    @Test fun sinkExceptionDoesNotKillTheCollector() {
        val seen = CopyOnWriteArrayList<StreamEvent>()
        var thrown = false
        val throwingSink =
            object : ChatDshRun.Sink {
                override fun event(e: StreamEvent) {
                    if (e is StreamEvent.Text && !thrown) {
                        thrown = true
                        throw RuntimeException("sink boom")
                    }
                    seen += e
                }

                override fun notice(
                    res: Int,
                    isError: Boolean,
                ) = Unit

                override fun failed(e: Throwable) = Unit
            }
        val r = ChatDshRun(engine, scope, null, throwingSink, newSessionId = { "rec-basic" })
        r.send("[case:basic] Say hi.", emptyList())
        waitFor("prompt") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val gen = engine.gens.single()
        fixture("turn-basic").forEach(gen::send)
        waitFor("done after the throwing sink") { seen.any { it is StreamEvent.Done } }
        assertFalse("busy must clear when the turn's Done is processed", r.busy)
    }

    /** G1/D5: while an answered follow-up prompt runs as the next turn, busy stays true so Stop can stop it. */
    @Test fun busyStaysTrueWhileAnAnsweredFollowUpRuns() {
        val r = run()
        r.send("[case:basic] Say hi.", emptyList())
        waitFor("prompt") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val gen = engine.gens.single()
        r.send("and again", emptyList()) // steered into the running turn; answered prompts queue in the engine
        fixture("turn-basic").forEach(gen::send)
        waitFor("first done") { events.count { it is StreamEvent.Done } >= 1 }
        assertTrue("the follow-up is the next turn now: still busy", r.busy)
        fixture("turn-basic").forEach(gen::send)
        waitFor("second done") { events.count { it is StreamEvent.Done } >= 2 }
        assertFalse(r.busy)
    }

    @Test fun engineDyingWhileStartingParksTheTurn() {
        // Seen on the emulator (PLAN item 9): dsh exits during initialize, client() fails with "channel closed",
        // and no Closed update ever names a client this chat holds. P0-05: the message is kept, not dropped,
        // and the interrupted callback offers Continue / Send again instead of a failure.
        engine.startFailure = ClientClosedException()
        val r = run()
        r.send("hello", emptyList())
        waitFor("parked") { r.isParked() }
        waitFor("interrupted callback") { interruptedCount == 1 }
        assertEquals(1, interruptedCount)
        assertTrue(failures.isEmpty())
        assertFalse(r.busy)
        assertEquals(1, r.pendingCount())

        engine.startFailure = null
        assertTrue(r.continueTurn())
        waitFor("prompt after continue") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        assertEquals("hello", promptText(engine.gens.single().prompts().single()))
        assertTrue(r.busy)
        assertFalse(r.isParked())
    }

    /**
     * The park/send race: the engine dies while starting, so the turn parks. A new message sent in the middle
     * of that parking (here: from inside the interrupted callback, the exact window between the busy flag
     * clearing and the parked flag setting) must supersede the parked turn — the kept message goes first,
     * then the new one — and must not leave the run parked and busy at once.
     */
    @Test fun sendDuringParkNotificationSupersedesTheKeptTurnInOrder() {
        engine.startFailure = ClientClosedException()
        var fired = false
        var run: ChatDshRun? = null
        val racingSink =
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
                    if (!fired) {
                        fired = true
                        engine.startFailure = null
                        run?.send("again", emptyList())
                    }
                }

                override fun continuePrompt() = "CONTINUE"
            }
        run = ChatDshRun(engine, scope, null, racingSink, newSessionId = { "rec-basic" })
        run.send("hello", emptyList())
        waitFor("both prompts in order") { engine.gens.firstOrNull()?.prompts()?.size == 2 }
        val gen = engine.gens.single()
        assertEquals(
            "the kept message goes first, then the new one",
            listOf("hello", "again"),
            gen.prompts().map(::promptText),
        )
        assertFalse("the superseding send un-parks the turn", run.isParked())
        assertTrue("the running turn is busy", run.busy)
        fixture("turn-basic").forEach(gen::send)
        waitFor("done") { events.any { it is StreamEvent.Done } }
        assertFalse(run.busy)
    }

    @Test fun stopRestartsEngineAndNextPromptResumes() {
        val r = run()
        r.send("one", emptyList())
        waitFor("prompt") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val first = engine.gens.single()
        fixture("turn-basic").take(5).forEach(first::send) // up to turn/start: the turn is running
        waitFor("init") { events.contains(StreamEvent.Init("rec-basic")) }

        r.stop()
        waitFor("synthesized done") { events.any { it is StreamEvent.Done } }
        assertEquals(StreamEvent.Done("rec-basic", false, null, null, emptyList(), 0), events.last())
        assertTrue("stop must stop the engine", first.dead)
        assertFalse(r.busy)

        events.clear()
        r.send("two", emptyList())
        waitFor("second engine prompt") { engine.gens.size == 2 && engine.gens[1].prompts().isNotEmpty() }
        val second = engine.gens[1]
        assertEquals(
            listOf("open", "session/prompt"),
            second.frames.map { it.method() },
        )
        assertEquals("rec-basic", second.frames[0].params()["sessionId"]!!.jsonPrimitive.content)
        assertEquals("two", promptText(second.prompts().single()))
        assertEquals(StreamEvent.Init("rec-basic"), events.first())
        assertTrue("a user stop is not an engine failure", R.string.engine_restarting !in notices)
    }

    @Test fun engineDeathMidTurnResumesSession() {
        val r = run()
        r.send("one", emptyList())
        waitFor("prompt") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val first = engine.gens.single()
        fixture("turn-basic").take(5).forEach(first::send)
        waitFor("init") { events.contains(StreamEvent.Init("rec-basic")) }

        first.die() // the engine process crashed; the message was never claimed (no user/message logged)
        waitFor("restart notice") { R.string.engine_restarting in notices }
        waitFor("second engine prompt") { engine.gens.size == 2 && engine.gens[1].prompts().isNotEmpty() }
        val second = engine.gens[1]
        assertEquals("open", second.frames.first().method())
        assertEquals("rec-basic", second.frames.first().params()["sessionId"]!!.jsonPrimitive.content)
        assertEquals("the pending message is sent again, not lost", "one", promptText(second.prompts().single()))
        assertTrue("the turn goes on", r.busy)
        assertFalse(events.any { it is StreamEvent.Done })

        fixture("turn-basic").forEach(second::send)
        waitFor("done") { events.any { it is StreamEvent.Done } }
        assertFalse(r.busy)
        assertTrue(failures.isEmpty())
    }

    @Test fun imagesSentAsAttachments() {
        val r = run()
        r.send("see", listOf("image/png" to "QUJD", "image/jpeg" to "REVG"))
        waitFor("prompt") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val blocks = engine.gens.single().prompts().single().params()["contentBlocks"]!!.jsonArray
        assertEquals(3, blocks.size)
        assertEquals("text", blocks[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("image", blocks[1].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("image/png", blocks[1].jsonObject["mimeType"]!!.jsonPrimitive.content)
        assertEquals("QUJD", blocks[1].jsonObject["data"]!!.jsonPrimitive.content)
        assertEquals("image/jpeg", blocks[2].jsonObject["mimeType"]!!.jsonPrimitive.content)
        assertEquals("REVG", blocks[2].jsonObject["data"]!!.jsonPrimitive.content)
    }

    @Test fun stopDuringColdStartSendsNothing() {
        val gate = CompletableDeferred<Unit>()
        engine.startGate = gate
        val r = run()
        r.send("ghost", emptyList())
        waitFor("start entered") { engine.startsEntered == 1 }
        r.stop() // the engine is still booting; the chat has its own name from the first word on
        assertEquals(listOf<StreamEvent>(StreamEvent.Done("rec-basic", false, null, null, emptyList(), 0)), events.toList())
        gate.complete(Unit) // the boot would finish now
        Thread.sleep(300)
        assertTrue("no ghost prompt after stop", engine.gens.none { it.prompts().isNotEmpty() })
        assertFalse(r.busy)

        engine.startGate = null
        r.send("real", emptyList())
        waitFor("prompt") { engine.gens.any { it.prompts().isNotEmpty() } }
        val prompts = engine.gens.flatMap { it.prompts() }
        assertEquals(listOf("real"), prompts.map(::promptText))
        assertEquals("exactly one Done (the stop), never a second from a ghost turn", 1, events.count { it is StreamEvent.Done })
    }

    @Test fun stoppingOneChatParksTheOthersTurnWithoutRestarting() {
        // P0-05 pt4: chat A's stop takes the shared engine down, but B's turn is kept apart — parked with
        // Continue / Send again, never auto-resent on a restarted engine.
        val eventsB = CopyOnWriteArrayList<StreamEvent>()
        val noticesB = CopyOnWriteArrayList<Int>()
        var interruptedB = 0
        val sinkB =
            object : ChatDshRun.Sink {
                override fun event(e: StreamEvent) {
                    eventsB += e
                }

                override fun notice(
                    res: Int,
                    isError: Boolean,
                ) {
                    noticesB += res
                }

                override fun failed(e: Throwable) {
                    failures += e
                }

                override fun interrupted() {
                    interruptedB++
                }
            }
        val a = run()
        val b = ChatDshRun(engine, scope, null, sinkB, newSessionId = { "chat-b" })
        a.send("from a", emptyList())
        b.send("from b", emptyList())
        waitFor("both prompts") { engine.gens.size == 1 && engine.gens[0].prompts().size == 2 }

        a.stop()
        waitFor("b parked") { b.isParked() }
        waitFor("b interrupted callback") { interruptedB == 1 }
        assertEquals(listOf(R.string.engine_stopped_by_other), noticesB.toList())
        assertEquals(1, interruptedB)
        assertFalse(b.busy)
        assertEquals(1, b.pendingCount())
        assertTrue("no synthesized Done: the turn is kept, not ended", eventsB.none { it is StreamEvent.Done })
        Thread.sleep(300)
        assertEquals("b's message is not auto re-sent on a new engine", 1, engine.gens.size)
        assertTrue(R.string.engine_restarting !in notices && R.string.engine_restarting !in noticesB)
        waitFor("a done") { events.count { it is StreamEvent.Done } == 1 }

        assertTrue(b.continueTurn())
        waitFor("b prompt on the new engine") { engine.gens.size == 2 && engine.gens[1].prompts().isNotEmpty() }
        val second = engine.gens[1]
        assertEquals("chat-b", second.frames.first().params()["sessionId"]!!.jsonPrimitive.content)
        assertEquals("from b", promptText(second.prompts().single()))
        assertEquals("chat-b", b.sessionId)
    }

    @Test fun anotherChatsStopDuringMyColdStartParksMyTurnWithANotice() {
        val gate = CompletableDeferred<Unit>()
        engine.startGate = gate
        val a = run()
        val bEvents = CopyOnWriteArrayList<StreamEvent>()
        val bNotices = CopyOnWriteArrayList<Int>()
        var interruptedB = 0
        val b =
            ChatDshRun(
                engine,
                scope,
                null,
                object : ChatDshRun.Sink {
                    override fun event(e: StreamEvent) {
                        bEvents += e
                    }

                    override fun notice(
                        res: Int,
                        isError: Boolean,
                    ) {
                        bNotices += res
                    }

                    override fun failed(e: Throwable) {
                        failures += e
                    }

                    override fun interrupted() {
                        interruptedB++
                    }
                },
                newSessionId = { "chat-b" },
            )
        b.send("from b", emptyList())
        waitFor("b's cold start entered") { engine.startsEntered == 1 }
        a.stop() // chat A stops the engine while it is still starting for B
        gate.complete(Unit)
        waitFor("b parked") { b.isParked() }
        waitFor("b interrupted callback") { interruptedB == 1 }
        assertEquals(listOf(R.string.engine_stopped_by_other), bNotices.toList())
        assertEquals(1, interruptedB)
        assertFalse("b is not left in a dead turn", b.busy)
        assertTrue(failures.isEmpty())
        assertEquals(1, b.pendingCount())

        engine.startGate = null
        b.send("again", emptyList())
        waitFor("b prompts") { engine.gens.flatMap { it.prompts() }.size == 2 }
        val prompts = engine.gens.flatMap { it.prompts() }.map(::promptText)
        assertEquals("the kept message goes first, then the new one", listOf("from b", "again"), prompts)
        val firstPrompt = engine.gens.flatMap { it.prompts() }[0]
        assertFalse("a new turn, not a steer into a dead one", firstPrompt.params().containsKey("mode"))
    }

    @Test fun loggedFollowUpMessageIsNotResentButTheTurnContinuesAfterEngineDeath() {
        // session/prompt answers with the id of the message it logs (dsh-sdk-jsonrpc-server prompt returns message.id
        // of the message handed to followup/steer); turn-basic logs it as user/message data.id.
        // P0-05: a logged message is never sent again — after the restart the turn continues with a
        // continue prompt on the resumed session instead of ending lost.
        val loggedId = "e3227dc3-95fc-460b-8f9e-c738c687f43a"
        engine.messageIds = { loggedId }
        val r = run(session = "rec-basic") // a known session: this is a follow-up turn
        r.send("[case:basic] Say hi.", emptyList())
        waitFor("prompt") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val first = engine.gens.single()
        assertEquals("open", first.frames.first().method())
        // The recorded turn replayed as turn 2, up to and including its user/message.
        val followUp = fixture("turn-basic").map { it.replace("\"turn\":1", "\"turn\":2") }
        val userMessage = followUp.indexOfFirst { it.contains("\"type\":\"user/message\"") }
        assertTrue(userMessage > 0)
        followUp.take(userMessage + 1).forEach(first::send)
        waitFor("logged message claimed") { r.pendingCount() == 0 }

        first.die() // crash after the engine logged the message
        waitFor("continue prompt on the new engine") { engine.gens.size == 2 && engine.gens[1].prompts().isNotEmpty() }
        val second = engine.gens[1]
        assertEquals("open", second.frames.first().method())
        assertEquals("rec-basic", second.frames.first().params()["sessionId"]!!.jsonPrimitive.content)
        assertEquals("not sent twice; the turn continues", listOf("CONTINUE"), second.prompts().map(::promptText))
        assertTrue(R.string.engine_restarting in notices)
        assertEquals(0, interruptedCount)
        assertTrue("the turn goes on", r.busy)
        assertEquals("rec-basic", r.sessionId)

        second.send(fixture("turn-basic")[12]) // turn/end
        waitFor("done") { events.any { it is StreamEvent.Done } }
        assertFalse(r.busy)
        assertEquals(1, engine.gens.flatMap { it.prompts() }.count { promptText(it) == "[case:basic] Say hi." })
    }

    @Test fun aLoggedMessageIsMarkedDelivered() {
        val loggedId = "e3227dc3-95fc-460b-8f9e-c738c687f43a"
        engine.messageIds = { loggedId }
        val r = run(session = "rec-basic")
        r.send("[case:basic] Say hi.", emptyList())
        waitFor("prompt") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val gen = engine.gens.single()
        fixture("turn-basic").map { it.replace("\"turn\":1", "\"turn\":2") }.forEach(gen::send)
        waitFor("delivered") { events.any { it is StreamEvent.UserDelivered } }
        assertEquals(StreamEvent.UserDelivered(loggedId), events.first { it is StreamEvent.UserDelivered })
    }

    @Test fun unqueueAsksTheEngineToRemoveTheWaitingMessage() {
        val r = run()
        r.send("[case:basic] Say hi.", emptyList())
        waitFor("prompt") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val gen = engine.gens.single()
        val removed = kotlinx.coroutines.runBlocking { r.unqueue("m9") }
        assertTrue(removed)
        val f = gen.frames.last { it.method() == "remove" }
        assertEquals("rec-basic", f.params()["sessionId"]!!.jsonPrimitive.content)
        assertEquals("m9", f.params()["itemId"]!!.jsonPrimitive.content)
    }

    @Test fun subagentStopAsksForOneAgentAndListAsksForTheConversation() {
        val r = run()
        r.send("[case:basic] Say hi.", emptyList())
        waitFor("prompt") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val gen = engine.gens.single()
        kotlinx.coroutines.runBlocking {
            gen.client.subagentStop("rec-basic", "C")
            assertEquals(emptyList<SubagentRow>(), gen.client.subagentList("rec-basic"))
        }
        val stop = gen.frames.last { it.method() == "stopHelper" }
        assertEquals("C", stop.params()["agent"]!!.jsonPrimitive.content)
        assertEquals("rec-basic", gen.frames.last { it.method() == "helpers" }.params()["sessionId"]!!.jsonPrimitive.content)
    }

    /** P0-05: the engine dies while the reply is streaming — the partial reply stays and the turn
     * auto-continues once on the resumed session, without re-sending the logged user message. */
    @Test fun killDuringStreamingKeepsPartialReplyAndContinuesOnce() {
        engine.messageIds = { "e3227dc3-95fc-460b-8f9e-c738c687f43a" }
        val r = run()
        r.send("[case:basic] Say hi.", emptyList())
        waitFor("prompt") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val first = engine.gens.single()
        fixture("turn-basic").take(10).forEach(first::send) // through assistant/message: a partial reply
        waitFor("partial text") { events.any { it is StreamEvent.Text } }
        waitFor("logged") { r.pendingCount() == 0 }

        first.die()
        waitFor("continue prompt") { engine.gens.size == 2 && engine.gens[1].prompts().isNotEmpty() }
        val second = engine.gens[1]
        assertEquals("rec-basic", second.frames.first().params()["sessionId"]!!.jsonPrimitive.content)
        assertEquals(listOf("CONTINUE"), second.prompts().map(::promptText))
        assertTrue("the partial reply reached the chat before the death", events.any { it is StreamEvent.Text })
        assertEquals(0, interruptedCount)
        assertTrue(r.busy)
        assertEquals("rec-basic", r.sessionId)

        second.send(fixture("turn-basic")[12]) // turn/end
        waitFor("done") { events.any { it is StreamEvent.Done } }
        assertFalse(r.busy)
        assertEquals(listOf(R.string.engine_restarting), notices.toList())
        assertEquals(1, engine.gens.flatMap { it.prompts() }.count { promptText(it) == "[case:basic] Say hi." })
    }

    /** P0-05: the engine dies during a tool call. The recovery resumes the conversation with a continue
     * prompt — the original prompt is not replayed, so the model is never asked to redo the step from
     * scratch (a tool cut off mid-run is also UNKNOWN to McpHandler's ledger and asks before repeating). */
    @Test fun killDuringToolCallContinuesWithoutReplayingTheOriginalPrompt() {
        engine.messageIds = { "e3227dc3-95fc-460b-8f9e-c738c687f43a" }
        val r = run()
        r.send("[case:basic] Say hi.", emptyList())
        waitFor("prompt") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val first = engine.gens.single()
        fixture("turn-basic").take(8).forEach(first::send) // through user/message: the prompt is logged
        waitFor("logged") { r.pendingCount() == 0 }
        val toolCall =
            """{"jsonrpc":"2.0","method":"session.event",""" +
                """"params":{"sessionId":"rec-basic","event":{"type":"tool/call","seq":17,""" +
                """"time":1,"data":{"callId":"call-1","name":"mcp__phone__screen_tap",""" +
                """"arguments":"{\"node\":\"n3\"}"}}}}"""
        first.send(toolCall)
        waitFor("tool use") { events.any { it is StreamEvent.ToolUse } }

        first.die()
        waitFor("continue prompt") { engine.gens.size == 2 && engine.gens[1].prompts().isNotEmpty() }
        val second = engine.gens[1]
        assertEquals("open", second.frames.first().method())
        assertEquals("rec-basic", second.frames.first().params()["sessionId"]!!.jsonPrimitive.content)
        assertEquals("no replay of the original prompt", listOf("CONTINUE"), second.prompts().map(::promptText))
        assertEquals(1, events.count { it is StreamEvent.ToolUse })
        assertEquals(0, interruptedCount)
        assertTrue(r.busy)

        second.send(fixture("turn-basic")[12]) // turn/end
        waitFor("done") { events.any { it is StreamEvent.Done } }
        assertFalse(r.busy)
    }

    /** P0-05: the auto-retry also dies — the turn parks (partial reply kept, no Done, session kept) and
     * Continue resumes it on a fresh engine with a fresh auto-retry budget. */
    @Test fun secondEngineDeathParksTheTurnAndContinueResumesIt() {
        engine.messageIds = { "e3227dc3-95fc-460b-8f9e-c738c687f43a" }
        val r = run()
        r.send("[case:basic] Say hi.", emptyList())
        waitFor("prompt") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val first = engine.gens.single()
        fixture("turn-basic").take(10).forEach(first::send)
        waitFor("partial text") { events.any { it is StreamEvent.Text } }
        waitFor("logged") { r.pendingCount() == 0 }

        first.die()
        waitFor("auto-retry prompt") { engine.gens.size == 2 && engine.gens[1].prompts().isNotEmpty() }
        engine.gens[1].die()
        waitFor("parked") { r.isParked() }
        waitFor("interrupted callback") { interruptedCount == 1 }
        assertEquals(1, interruptedCount)
        assertTrue(R.string.engine_turn_interrupted in notices)
        assertFalse(r.busy)
        assertTrue("the partial reply is kept", events.any { it is StreamEvent.Text })
        assertTrue("no Done: the turn is parked, not finished", events.none { it is StreamEvent.Done })
        assertEquals("rec-basic", r.sessionId)
        assertEquals(listOf("CONTINUE"), engine.gens[1].prompts().map(::promptText))

        assertTrue(r.continueTurn())
        waitFor("prompt after continue") { engine.gens.size == 3 && engine.gens[2].prompts().isNotEmpty() }
        val third = engine.gens[2]
        assertEquals("rec-basic", third.frames.first().params()["sessionId"]!!.jsonPrimitive.content)
        assertEquals(listOf("CONTINUE"), third.prompts().map(::promptText))
        assertFalse(r.isParked())
        assertTrue(r.busy)

        third.send(fixture("turn-basic")[12]) // turn/end
        waitFor("done") { events.any { it is StreamEvent.Done } }
        assertFalse(r.busy)
        assertEquals(1, engine.gens.flatMap { it.prompts() }.count { promptText(it) == "[case:basic] Say hi." })
    }

    /**
     * The onClosed check-then-act race: the close decides no recovery is possible, then (before it can park) the
     * turn ends and a new message starts a new turn. The stale close must not park the new turn — parking it
     * would leave the chat parked after its Done, with Continue doing nothing. The interleaving is driven from
     * inside continuePrompt (the one callback the close performs while deciding): stop the old turn, send the
     * new message, and report no continue prompt so the close falls through to its park path.
     */
    @Test fun staleCloseDoesNotParkTheTurnThatSupersededIt() {
        engine.messageIds = { "e3227dc3-95fc-460b-8f9e-c738c687f43a" }
        var fired = false
        var run: ChatDshRun? = null
        val racingSink =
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

                override fun continuePrompt(): String {
                    if (!fired) {
                        fired = true
                        run?.stop()
                        run?.send("new", emptyList())
                        return ""
                    }
                    return "CONTINUE"
                }
            }
        val r = ChatDshRun(engine, scope, null, racingSink, newSessionId = { "rec-basic" })
        run = r
        r.send("one", emptyList())
        waitFor("prompt") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val first = engine.gens.single()
        fixture("turn-basic").take(8).forEach(first::send) // through user/message: "one" is logged
        waitFor("logged") { r.pendingCount() == 0 }

        first.die()
        waitFor("new turn prompt") { engine.gens.size == 2 && engine.gens[1].prompts().isNotEmpty() }
        val second = engine.gens[1]
        assertEquals(
            "the superseding message is delivered",
            listOf("new"),
            second.prompts().map(::promptText).distinct(),
        )

        fixture("turn-basic").forEach(second::send)
        waitFor("done") { events.count { it is StreamEvent.Done } >= 2 }
        fixture("turn-basic").forEach(second::send)
        waitFor("second done") { events.count { it is StreamEvent.Done } >= 3 }
        Thread.sleep(200)
        assertFalse("the finished turn is not left parked", r.isParked())
        assertFalse(r.busy)
        assertEquals("the stale close never parked anything", 0, interruptedCount)
        assertFalse(R.string.engine_turn_interrupted in notices)
    }

    /**
     * recoveryMessages must not call [ChatDshRun.Sink.continuePrompt] under the state lock: the sink is chat/UI
     * code and may block on that lock (or anything else). The sink probes the lock from a second thread while
     * continuePrompt runs; the probe must be able to finish before continuePrompt returns.
     */
    @Test fun continuePromptRunsBeforeTheStateLock() {
        engine.messageIds = { "e3227dc3-95fc-460b-8f9e-c738c687f43a" }
        var probeFinishedBeforeReturn = false
        var run: ChatDshRun? = null
        val probingSink =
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

                override fun continuePrompt(): String {
                    val probe = Thread { run?.isParked() }
                    probe.start()
                    probe.join(3_000)
                    probeFinishedBeforeReturn = !probe.isAlive
                    return "CONTINUE"
                }
            }
        val r = ChatDshRun(engine, scope, null, probingSink, newSessionId = { "rec-basic" })
        run = r
        r.send("[case:basic] Say hi.", emptyList())
        waitFor("prompt") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val first = engine.gens.single()
        fixture("turn-basic").take(10).forEach(first::send)
        waitFor("partial text") { events.any { it is StreamEvent.Text } }
        waitFor("logged") { r.pendingCount() == 0 }

        first.die()
        waitFor("continue prompt") { engine.gens.size == 2 && engine.gens[1].prompts().isNotEmpty() }
        assertTrue("continuePrompt must not run while the state lock is held", probeFinishedBeforeReturn)
        assertEquals(listOf("CONTINUE"), engine.gens[1].prompts().map(::promptText))

        engine.gens[1].send(fixture("turn-basic")[12]) // turn/end
        waitFor("done") { events.any { it is StreamEvent.Done } }
        assertFalse(r.busy)
    }

    /** P0-05: the message was never logged and both engines die — Send again delivers the kept original
     * exactly once on the next engine, on the same session. */
    @Test fun resendAfterSecondDeathDeliversTheKeptMessageOnce() {
        val r = run()
        r.send("one", emptyList())
        waitFor("prompt") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val first = engine.gens.single()
        fixture("turn-basic").take(5).forEach(first::send) // never logged (no user/message)

        first.die()
        waitFor("auto-retry prompt") { engine.gens.size == 2 && engine.gens[1].prompts().isNotEmpty() }
        assertEquals(listOf("one"), engine.gens[1].prompts().map(::promptText))
        engine.gens[1].die()
        waitFor("parked") { r.isParked() }
        waitFor("interrupted callback") { interruptedCount == 1 }
        assertEquals(1, interruptedCount)
        assertTrue(R.string.engine_turn_interrupted in notices)
        assertFalse(r.busy)
        assertEquals(1, r.pendingCount())
        assertTrue(events.none { it is StreamEvent.Done })
        assertEquals("rec-basic", r.sessionId)

        assertTrue(r.resendTurn())
        waitFor("prompt after resend") { engine.gens.size == 3 && engine.gens[2].prompts().isNotEmpty() }
        val third = engine.gens[2]
        assertEquals("open", third.frames.first().method())
        assertEquals("rec-basic", third.frames.first().params()["sessionId"]!!.jsonPrimitive.content)
        assertEquals("exactly one delivery of the kept message", listOf("one"), third.prompts().map(::promptText))

        fixture("turn-basic").forEach(third::send)
        waitFor("done") { events.any { it is StreamEvent.Done } }
        assertFalse(r.busy)
        assertTrue(failures.isEmpty())
    }

    /** P0-05: reconnect itself fails (the engine will not start) — the turn parks with the actions
     * offered, and Continue works once the engine starts again. */
    @Test fun reconnectFailureWhileStartingParksTheTurn() {
        val r = run()
        r.send("hello", emptyList())
        waitFor("prompt") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val first = engine.gens.single()
        fixture("turn-basic").take(5).forEach(first::send)

        engine.startFailure = ClientClosedException()
        first.die()
        waitFor("parked") { r.isParked() }
        waitFor("interrupted callback") { interruptedCount == 1 }
        assertEquals(1, interruptedCount)
        assertTrue(R.string.engine_turn_interrupted in notices)
        assertTrue(failures.isEmpty())
        assertFalse(r.busy)
        assertEquals(1, r.pendingCount())
        assertEquals(1, engine.gens.size)

        engine.startFailure = null
        assertTrue(r.continueTurn())
        waitFor("prompt after continue") { engine.gens.size == 2 && engine.gens[1].prompts().isNotEmpty() }
        val second = engine.gens[1]
        assertEquals("rec-basic", second.frames.first().params()["sessionId"]!!.jsonPrimitive.content)
        assertEquals(listOf("hello"), second.prompts().map(::promptText))
        assertTrue(r.busy)
    }

    @Test fun chatOnlyMarkerRerunsOnceWithFullToolsAndStaysHidden() {
        val stats = DecisionStats()
        val r =
            ChatDshRun(
                engine,
                scope,
                null,
                sink,
                newSessionId = { "rec-basic" },
                onChatOnlyOverridden = { stats.recordChatOnlyOverridden() },
            )
        val ask = "Bütçemde ne kadar kaldı?"
        r.send(ask, emptyList(), mode = chatOnlyMode())
        waitFor("chat-only prompt") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val gen = engine.gens.single()

        val markerTurn =
            fixture("turn-basic").take(13).map { it.replace("Hello from the fake model.", NEEDS_TOOLS_MARKER) }
        markerTurn.forEach(gen::send)

        waitFor("rerun prompt") { gen.prompts().size == 2 }
        assertEquals("the same user message runs again exactly once", listOf(ask, ask), gen.prompts().map(::promptText))
        val modes = gen.prompts().map { it.params()["mode"] ?: JsonNull }
        assertEquals(2, modes.size)
        assertTrue(modes[0].toString().contains("chat-only"))
        assertEquals("the rerun sends no mode: full tools are back", JsonNull, modes[1])
        assertTrue("the marker never reaches the UI", events.none { it is StreamEvent.Text })
        assertTrue("the first Done is swallowed, the turn goes on", events.none { it is StreamEvent.Done })
        assertTrue(r.busy)
        assertEquals(1, stats.state.value.chatOnlyOverridden)
        assertEquals("no duplicate user message reaches the chat", 1, events.count { it is StreamEvent.UserMessageId })

        val answerTurn =
            fixture("turn-basic").map {
                it.replace("\"turn\":1", "\"turn\":2").replace("Hello from the fake model.", "35 TL kaldı.")
            }
        answerTurn.forEach(gen::send)
        waitFor("rerun done") { events.any { it is StreamEvent.Done } }
        assertEquals(listOf("35 TL kaldı."), events.filterIsInstance<StreamEvent.Text>().map { it.text })
        assertEquals(1, events.count { it is StreamEvent.Done })
        assertEquals(2, gen.prompts().size)
        assertEquals(1, stats.state.value.chatOnlyOverridden)
        assertFalse(r.busy)
    }
}

/** Record the actual ChatHost calls and replay the existing stream fixtures without a transport. */
class Gen : ChatHost {
    val frames = CopyOnWriteArrayList<JsonObject>()
    private lateinit var emit: (String, JsonObject) -> Unit
    val client = DshClient(this)

    @Volatile var dead = false
        private set
    private var prompts = 0

    @Volatile var messageIds: () -> String = { "m${++prompts}" }

    override fun attach(emit: (String, JsonObject) -> Unit) {
        this.emit = emit
    }

    private fun record(
        method: String,
        session: String,
        args: JsonObject = JsonObject(emptyMap()),
    ) {
        frames +=
            buildJsonObject {
                put("method", method)
                put(
                    "params",
                    buildJsonObject {
                        put("sessionId", session)
                        args.forEach { (key, value) -> put(key, value) }
                    },
                )
            }
    }

    override suspend fun open(session: String) = record("open", session)

    override fun prompt(
        session: String,
        text: String,
        route: DshRoute?,
        images: List<Pair<String, String>>,
        mode: JsonObject?,
    ): String {
        record(
            "session/prompt",
            session,
            buildJsonObject {
                route?.let {
                    put("provider", it.provider)
                    put("model", it.model)
                }
                mode?.let { put("mode", it) }
                put(
                    "contentBlocks",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("type", "text")
                                put("text", text)
                            },
                        )
                        for ((mime, bytes) in images) {
                            add(
                                buildJsonObject {
                                    put("type", "image")
                                    put("mimeType", mime)
                                    put("data", bytes)
                                },
                            )
                        }
                    },
                )
            },
        )
        return messageIds()
    }

    override fun fork(
        session: String,
        child: String,
        message: String,
    ): Int = error("unexpected fork")

    override fun remove(
        session: String,
        message: String,
    ) = record("remove", session, buildJsonObject { put("itemId", message) })

    override fun helpers(session: String): List<SubagentRow> {
        record("helpers", session)
        return emptyList()
    }

    override fun stopHelper(
        session: String,
        id: String,
    ) = record("stopHelper", session, buildJsonObject { put("agent", id) })

    override fun stop(session: String) = record("stop", session)

    override fun stopAll() = record("stopAll", "")

    fun send(line: String) {
        if (dead) return
        val params = Json.parseToJsonElement(line).jsonObject["params"]?.jsonObject ?: return
        emit(params.getValue("sessionId").jsonPrimitive.content, params["event"]?.jsonObject ?: return)
    }

    fun die() {
        dead = true
        client.close()
    }
}

class FakeDshEngine(private val scope: CoroutineScope) : DshEngine {
    private val relay = EngineRelay(scope)
    val gens = CopyOnWriteArrayList<Gen>()
    private var gen: Gen? = null
    private val stopped = Collections.synchronizedSet(HashSet<DshClient>())

    @Volatile private var generation = 0

    /** When set, client() waits on it before starting a generation (a cold start in progress). */
    @Volatile var startGate: CompletableDeferred<Unit>? = null

    @Volatile var startsEntered = 0

    /** When set, client() throws it: the engine died while starting (EngineConnection.start). */
    @Volatile var startFailure: Exception? = null

    /** messageIds for each new generation (null: m1, m2, ...). */
    @Volatile var messageIds: (() -> String)? = null

    override val updates: SharedFlow<EngineUpdate> = relay.updates
    override val current: DshClient? @Synchronized get() = gen?.takeIf { !it.dead }?.client

    override suspend fun client(): DshClient {
        current?.let { return it }
        val before = generation
        startsEntered++
        startGate?.await()
        if (generation != before) throw EngineStoppedException()
        startFailure?.let { throw it }
        return start()
    }

    @Synchronized private fun start(): DshClient {
        gen?.takeIf { !it.dead }?.let { return it.client }
        val g = Gen()
        messageIds?.let { g.messageIds = it }
        relay.attach(g.client, intentional = { g.client in stopped })
        gens += g
        gen = g
        return g.client
    }

    @Synchronized override fun stop() {
        generation++
        gen?.let { stopped += it.client }
        gen?.die()
        gen = null
    }
}
