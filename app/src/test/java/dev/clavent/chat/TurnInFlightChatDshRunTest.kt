package dev.clavent.chat

import dev.clavent.engine.ClientClosedException
import dev.clavent.engine.ReadRecovery
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Item 28 (app death mid-turn) cases for [ChatDshRun] against the scripted engine of [ChatDshRunTest]:
 * split out only because that class is at detekt's LargeClass budget. The name keeps the
 * `*ChatDshRunTest` test filter matching these cases too.
 */
class TurnInFlightChatDshRunTest {
    @get:Rule val tmp = TemporaryFolder()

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
            check(System.currentTimeMillis() < end) { "timed out waiting for $what; events=$events" }
            Thread.sleep(10)
        }
    }

    private fun fixture(name: String): List<String> {
        val lines = checkNotNull(javaClass.getResourceAsStream("/dsh/$name.jsonl")).bufferedReader().readLines()
        return lines.filter { it.isNotBlank() }
    }

    private fun JsonObject.method() = this["method"]!!.jsonPrimitive.content

    private fun JsonObject.params() = this["params"]!!.jsonObject

    private fun Gen.prompts() = frames.filter { it.method() == "session/prompt" }

    private fun promptText(f: JsonObject): String {
        val blocks = f.params()["contentBlocks"]!!.jsonArray
        return blocks[0].jsonObject["text"]!!.jsonPrimitive.content
    }

    private fun inFlightStore() = TurnInFlightStore(File(tmp.root, "turn-in-flight"))

    /** App death mid-turn: the record is written at turn start and cleared at Done, so a leftover means killed. */
    @Test fun turnInFlightRecordWrittenAtStartAndClearedAtDone() {
        val store = inFlightStore()
        val r =
            ChatDshRun(engine, scope, null, sink, newSessionId = { "rec-basic" }).also { it.inFlight = store }
        r.send("[case:basic] Say hi.", emptyList())
        waitFor("record with the prompt's message id") { store.find("rec-basic")?.userMessageId == "m1" }
        assertTrue(store.find("rec-basic")!!.startedAtMillis > 0)

        fixture("turn-basic").forEach(engine.gens.single()::send)
        waitFor("done") { events.any { it is StreamEvent.Done } }
        waitFor("record cleared at Done") { store.find("rec-basic") == null }
        assertFalse(r.busy)
    }

    @Test fun turnInFlightRecordClearedOnStop() {
        val store = inFlightStore()
        val r =
            ChatDshRun(engine, scope, "rec-basic", sink, newSessionId = { "rec-basic" }).also { it.inFlight = store }
        r.send("one", emptyList())
        waitFor("record written") { store.find("rec-basic") != null }
        waitFor("prompt") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }

        r.stop()
        waitFor("synthesized done") { events.any { it is StreamEvent.Done } }
        assertNull("a deliberate stop is not a killed turn", store.find("rec-basic"))
        assertFalse(r.busy)
    }

    /** The stop lands between the engine taking the prompt and its id being written: no record may come back. */
    @Test fun stopWhileThePromptIsTakenLeavesNoRecord() {
        val store = inFlightStore()
        lateinit var r: ChatDshRun
        engine.messageIds = {
            r.stop()
            "m1"
        }
        r = ChatDshRun(engine, scope, "rec-basic", sink, newSessionId = { "rec-basic" }).also { it.inFlight = store }
        r.send("one", emptyList())
        waitFor("prompt taken") { events.any { it is StreamEvent.UserMessageId } || events.any { it is StreamEvent.Done } }
        Thread.sleep(200)
        assertNull("the stopped turn is not a killed turn", store.find("rec-basic"))
        assertFalse(r.busy)
    }

    /** Park clears the record (the in-memory park already offers the actions); Continue writes it again. */
    @Test fun turnInFlightRecordClearedOnParkAndRewrittenOnContinue() {
        val store = inFlightStore()
        // The gate holds the delivery before the failing client() call, so the record written at send is
        // observable before the park (and its clear) can run.
        val gate = CompletableDeferred<Unit>()
        engine.startGate = gate
        engine.startFailure = ClientClosedException()
        val r =
            ChatDshRun(engine, scope, "rec-basic", sink, newSessionId = { "rec-basic" }).also { it.inFlight = store }
        r.send("hello", emptyList())
        waitFor("record written at send") { store.find("rec-basic") != null }
        gate.complete(Unit)
        waitFor("parked") { r.isParked() }
        // Parked flips inside the state lock; the record is cleared right after it, so wait for the clear.
        waitFor("record cleared at park") { store.find("rec-basic") == null }
        assertNull("park clears the record", store.find("rec-basic"))

        engine.startFailure = null
        assertTrue(r.continueTurn())
        waitFor("prompt after continue") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        waitFor("record rewritten on resume") { store.find("rec-basic") != null }
        assertTrue(r.busy)
    }

    /** A leftover record (the app died mid-turn) restores this chat — and only this chat — as parked. */
    @Test fun leftoverRecordRestoresParkedTurnForTheRightChatOnly() {
        val store = inFlightStore()
        store.mark("rec-basic", "m1", System.currentTimeMillis())

        val other =
            ChatDshRun(engine, scope, "other-chat", sink, newSessionId = { "other-chat" }).also { it.inFlight = store }
        assertFalse("no record for this chat: nothing to restore", other.restoreParkedTurn())
        assertFalse(other.isParked())

        val r = ChatDshRun(engine, scope, "rec-basic", sink, newSessionId = { "rec-basic" })
        r.inFlight = store
        assertTrue(r.restoreParkedTurn())
        assertTrue(r.isParked())
        assertFalse(r.busy)
        assertEquals(0, r.pendingCount())

        assertTrue(r.continueTurn())
        waitFor("continue prompt on the resumed session") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val gen = engine.gens.single()
        assertEquals("open", gen.frames.first().method())
        assertEquals(listOf("CONTINUE"), gen.prompts().map(::promptText))
        waitFor("record rewritten on resume") { store.find("rec-basic") != null }

        gen.send(fixture("turn-basic")[12]) // turn/end
        waitFor("done") { events.any { it is StreamEvent.Done } }
        waitFor("record cleared at Done") { store.find("rec-basic") == null }
        assertFalse(r.busy)
    }

    @Test fun restoredReadKeepsItsRestrictionAndParksAfterAnotherCrash() {
        val store = inFlightStore()
        store.mark("rec-basic", "m1", 1)
        val r = ChatDshRun(engine, scope, "rec-basic", sink, newSessionId = { "rec-basic" })
        r.inFlight = store
        val mode = JsonObject(mapOf(ReadRecovery.READ to JsonObject(emptyMap())))
        assertTrue(r.restoreParkedTurn(mode))
        assertTrue(r.continueTurn())
        waitFor("continued") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val gen = engine.gens.single()
        assertEquals(mode, gen.prompts().single().params()["mode"])
        gen.die()
        waitFor("parked") { r.isParked() }
        assertEquals(1, engine.gens.size)
    }
}
