package dev.clavent.chat

import dev.clavent.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 2.0 report item 23: with no network a chat send used to sit "working" until the 3-minute
 * no-reply watchdog. The turn must now fail fast at dispatch (message kept, nothing sent),
 * and a network drop mid-turn must park the turn promptly instead of waiting out the
 * silence watchdog — which itself stays untouched.
 */
class ChatDshRunOfflineTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val engine = FakeDshEngine(scope)
    private val network = FakeNetworkProbe(online = true)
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

    private class FakeNetworkProbe(online: Boolean) : NetworkProbe {
        private val state = MutableStateFlow(online)

        override val online: Flow<Boolean> = state

        override fun isOnline(): Boolean = state.value

        fun setOnline(value: Boolean) {
            state.value = value
        }
    }

    @After fun tearDown() {
        engine.gens.forEach { it.die() }
        scope.cancel()
    }

    private fun run(
        silenceMs: Long = ChatDshRun.SILENCE_MS,
        offlineGraceMs: Long = 150,
    ): ChatDshRun {
        return ChatDshRun(
            engine,
            scope,
            null,
            sink,
            newSessionId = { "rec-basic" },
            silenceMs = silenceMs,
            offlineGraceMs = offlineGraceMs,
            network = network,
        )
    }

    private fun waitFor(
        what: String,
        ms: Long = 15_000,
        cond: () -> Boolean,
    ) {
        val end = System.currentTimeMillis() + ms
        while (!cond()) {
            check(System.currentTimeMillis() < end) { "timed out waiting for $what; events=$events notices=$notices" }
            Thread.sleep(10)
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

    @Test fun offlineSendDoesNotDispatchAndKeepsTheMessage() {
        network.setOnline(false)
        val r = run()
        r.send("hello", emptyList())
        waitFor("parked offline") { r.isParked() }
        waitFor("interrupted callback") { interruptedCount == 1 }
        assertEquals(listOf(R.string.chat_no_network), notices.toList())
        assertEquals(1, interruptedCount)
        assertTrue("the engine never starts for an offline send", engine.gens.isEmpty())
        assertEquals("the message is kept for the retry", 1, r.pendingCount())
        assertFalse(r.busy)
        assertTrue("no Done: the turn is parked, not finished", events.none { it is StreamEvent.Done })
        assertTrue(failures.isEmpty())
        Thread.sleep(300)
        assertTrue("still nothing dispatched", engine.gens.isEmpty())

        assertTrue("send again while still offline re-parks instead of dispatching", r.resendTurn())
        waitFor("offline again") { notices.count { it == R.string.chat_no_network } == 2 }
        assertTrue(engine.gens.isEmpty())
        assertEquals(1, r.pendingCount())

        network.setOnline(true)
        assertTrue(r.resendTurn())
        waitFor("prompt after reconnect") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val gen = engine.gens.single()
        assertEquals(listOf("hello"), gen.prompts().map(::promptText))
        fixture("turn-basic").forEach(gen::send)
        waitFor("done") { events.any { it is StreamEvent.Done } }
        assertFalse(events.filterIsInstance<StreamEvent.Done>().single().isError)
        assertEquals(0, r.pendingCount())
        assertEquals("the kept message is delivered exactly once", 1, gen.prompts().size)
    }

    @Test fun onlineSendDispatchesAsToday() {
        val r = run()
        r.send("[case:basic] Say hi.", emptyList())
        waitFor("prompt") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val gen = engine.gens.single()
        fixture("turn-basic").forEach(gen::send)
        waitFor("done") { events.any { it is StreamEvent.Done } }
        assertFalse(events.filterIsInstance<StreamEvent.Done>().single().isError)
        assertTrue("no offline notice while online", R.string.chat_no_network !in notices)
        assertEquals(1, gen.prompts().size)
        assertFalse(r.busy)
    }

    @Test fun networkDropMidTurnParksTheTurnQuickly() {
        // silenceMs far beyond the offline grace: parking must come from the network, not the watchdog.
        engine.messageIds = { "e3227dc3-95fc-460b-8f9e-c738c687f43a" }
        val r = run(silenceMs = 60_000)
        r.send("[case:basic] Say hi.", emptyList())
        waitFor("prompt") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val gen = engine.gens.single()
        fixture("turn-basic").take(10).forEach(gen::send) // through assistant/message: output produced
        waitFor("partial text") { events.any { it is StreamEvent.Text } }
        waitFor("logged") { r.pendingCount() == 0 }

        network.setOnline(false)
        waitFor("parked by the network drop") { r.isParked() }
        waitFor("interrupted callback") { interruptedCount == 1 }
        assertEquals(listOf(R.string.chat_no_network), notices.toList())
        assertEquals(1, interruptedCount)
        assertTrue("the engine is stopped like the silence watchdog stops it", gen.dead)
        assertTrue("no Done: the turn is parked, not finished", events.none { it is StreamEvent.Done })
        assertFalse(r.busy)

        network.setOnline(true)
        assertTrue(r.continueTurn())
        waitFor("continue prompt") { engine.gens.size == 2 && engine.gens[1].prompts().isNotEmpty() }
        assertEquals(
            "the logged prompt is not replayed",
            listOf("CONTINUE"),
            engine.gens[1].prompts().map(::promptText),
        )
        assertEquals(
            1,
            engine.gens.flatMap { it.prompts() }.count { promptText(it) == "[case:basic] Say hi." },
        )
        engine.gens[1].send(fixture("turn-basic")[12]) // turn/end
        waitFor("done") { events.any { it is StreamEvent.Done } }
        assertFalse(r.busy)
    }

    @Test fun networkDropWhileAToolRunsParksWhenTheToolFinishes() {
        engine.messageIds = { "e3227dc3-95fc-460b-8f9e-c738c687f43a" }
        val r = run(silenceMs = 60_000)
        r.send("[case:basic] Say hi.", emptyList())
        waitFor("prompt") { engine.gens.firstOrNull()?.prompts()?.isNotEmpty() == true }
        val gen = engine.gens.single()
        fixture("turn-basic").take(10).forEach(gen::send)
        waitFor("partial text") { events.any { it is StreamEvent.Text } }
        waitFor("logged") { r.pendingCount() == 0 }
        gen.send(
            eventLine(
                "tool/call",
                """{"callId":"call-1","name":"mcp__phone__screen_tap","arguments":"{\"node\":\"n3\"}"}""",
            ),
        )
        waitFor("tool use") { events.any { it is StreamEvent.ToolUse } }

        network.setOnline(false)
        Thread.sleep(600) // well past the offline grace
        assertFalse("a running tool is a legitimate wait, even offline", r.isParked())
        assertTrue(r.busy)
        assertFalse(gen.dead)

        gen.send(
            eventLine(
                "tool/result",
                """{"message":{"toolCallId":"call-1","content":[{"type":"text","text":"ok"}],"isError":false}}""",
            ),
        )
        waitFor("parked when the tool finished") { r.isParked() }
        waitFor("offline notice") { R.string.chat_no_network in notices }
        assertTrue(R.string.chat_no_network in notices)
        assertTrue("the engine is stopped", gen.dead)
        assertFalse(r.busy)
    }
}
