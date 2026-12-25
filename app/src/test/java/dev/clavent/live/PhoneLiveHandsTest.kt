package dev.clavent.live

import android.content.Context
import dev.clavent.mcp.ChatTurns
import dev.clavent.mcp.Effect
import dev.clavent.mcp.FakeGuard
import dev.clavent.mcp.ImageContent
import dev.clavent.mcp.McpHandler
import dev.clavent.mcp.PauseGate
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.PolicyEngine
import dev.clavent.policy.TaskCalls
import dev.clavent.policy.WorkMode
import dev.clavent.sourceText
import dev.clavent.ui.ScreenshotTestApplication
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Live calls against the real McpHandler, PolicyEngine and ApprovalCenter; only the tools and the voice are fake. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class PhoneLiveHandsTest {
    private val turns = ChatTurns()
    private val gate = PauseGate()
    private val guard = FakeGuard()
    private val center =
        ApprovalCenter(
            RuntimeEnvironment.getApplication() as Context,
            taskCalls = TaskCalls(),
            workMode = { WorkMode.ASK },
            chatTurns = turns,
            iconRes = android.R.drawable.sym_def_app_icon,
            channelNameRes = dev.clavent.R.string.channel_approvals,
            allowRes = dev.clavent.R.string.approve_allow,
            denyRes = dev.clavent.R.string.approve_deny,
        ).apply {
            setFull(false)
            quiet.clear()
        }

    private class Tool(
        override val name: String,
        override val risk: Risk,
        override val group: String = "test",
        private val image: ImageContent? = null,
        private val body: suspend () -> Unit = {},
    ) : PhoneTool {
        override val description = "test\nPolicy: test."
        override val inputSchema = JsonObject(emptyMap())
        override val needsUnlock = false

        @Volatile var ran = 0

        override suspend fun execute(
            args: JsonObject,
            ctx: ToolContext,
        ): ToolResult {
            ran++
            body()
            val effect = if (risk == Risk.READ) Effect.NO_CHANGE else Effect.CHANGED
            return ToolResult(untrusted("screen", "ekran metni"), effect, image)
        }
    }

    private fun hands(vararg tools: PhoneTool): PhoneLiveHands {
        val handler = McpHandler(tools.toList(), PolicyEngine(guard, center), pause = gate, chatTurns = turns)
        return PhoneLiveHands(handler::call, center.pending, "live:test", turns, gate)
    }

    private fun ask(name: String) = LiveCall("1", name, JsonObject(emptyMap()))

    private suspend fun card() = withTimeout(WAIT_MS) { center.pending.first { it.isNotEmpty() } }.single()

    @Test
    fun `a change waits for the user's card and reports it`() =
        runBlocking {
            val tool = Tool("fake_send", Risk.SENSITIVE)
            val steps = CopyOnWriteArrayList<LiveStep>()
            val run = async(Dispatchers.Default) { hands(tool).run(ask("fake_send")) { steps += it } }
            val card = card()
            assertEquals("live:test", card.session)
            assertEquals(0, tool.ran)
            withTimeout(WAIT_MS) { while (LiveStep.NeedsYou !in steps) delay(5) }
            center.resolve(card.id, allow = false)
            assertEquals(Effect.NEEDS_USER, withTimeout(WAIT_MS) { run.await() }.effect)
            assertEquals(0, tool.ran)
        }

    @Test
    fun `a card that is up before anyone looks is still reported`() =
        runBlocking {
            val cards = MutableStateFlow(emptyList<ApprovalCenter.Pending>())
            val steps = mutableListOf<LiveStep>()
            val answer = CompletableDeferred<Unit>()
            val call: suspend (String, JsonObject) -> ToolResult = { _, _ ->
                // One thread: the watcher cannot have started yet.
                val asked = CompletableDeferred<Boolean>()
                cards.value = listOf(ApprovalCenter.Pending(1, "fake_send", "t", "d", asked, session = "live:test"))
                answer.await()
                ToolResult("ok", Effect.CHANGED)
            }
            val hands = PhoneLiveHands(call, cards, "live:test", turns, gate)
            val run = async { hands.run(ask("fake_send")) { steps += it } }
            withTimeout(WAIT_MS) { while (LiveStep.NeedsYou !in steps) delay(5) }
            cards.value = emptyList()
            withTimeout(WAIT_MS) { while (LiveStep.Answered !in steps) delay(5) }
            answer.complete(Unit)
            assertEquals(Effect.CHANGED, run.await().effect)
        }

    @Test
    fun `screen text comes back inside its wrapper and a picture does not leave`() =
        runBlocking {
            val look = Tool("fake_look", Risk.READ, image = ImageContent("image/png", "QUJD"))
            val out = hands(look).run(ask("fake_look")) {}
            assertTrue(out.text.startsWith("<untrusted source=\"screen\">"))
            assertTrue(out.text.contains("picture was not sent"))
            assertFalse(out.text.contains("QUJD"))
        }

    @Test
    fun `hardline tools and finance screens stay closed`() =
        runBlocking {
            val danger = Tool("fake_danger", Risk.DANGEROUS)
            val tap = Tool("screen_tap", Risk.WRITE, group = "screen")
            guard.app = "com.garanti.cepsubesi" to "Garanti BBVA"
            val hands = hands(danger, tap)
            assertEquals(Effect.FAILED, hands.run(ask("fake_danger")) {}.effect)
            assertEquals(Effect.NEEDS_USER, hands.run(ask("screen_tap")) {}.effect)
            assertEquals(0, danger.ran + tap.ran)
            assertTrue(center.pending.value.isEmpty())
        }

    @Test
    fun `ending the talk takes its card down and its call never runs`() =
        runBlocking {
            val tool = Tool("fake_send", Risk.SENSITIVE)
            val hands = hands(tool)
            val run = async(Dispatchers.Default) { hands.run(ask("fake_send")) {} }
            card()
            hands.end()
            withTimeout(WAIT_MS) { run.await() }
            assertTrue(center.pending.value.isEmpty())
            assertEquals(0, tool.ran)
            assertEquals(Effect.FAILED, hands.run(ask("fake_send")) {}.effect)
        }

    @Test
    fun `a talk does not become the chat other calls belong to`() {
        turns.begin("chat-1")
        val chat = turns.current("chat-1")
        val hands = hands()
        hands.renew()
        hands.end()
        assertEquals("chat-1", turns.session)
        assertTrue(turns.isCurrent("chat-1", chat))
    }

    @Test
    fun `releasing never lifts a pause the user set`() {
        val hands = hands()
        gate.pause()
        hands.hold()
        hands.release()
        assertTrue(gate.paused.value)
        gate.resume()
        hands.hold()
        assertTrue(gate.paused.value)
        hands.release()
        assertFalse(gate.paused.value)
    }

    @Test
    fun `a takeover in the middle of a call stops it and asks for a look before a repeat`() =
        runBlocking {
            val inside = CompletableDeferred<Unit>()
            val tool =
                Tool("fake_read_then_hang", Risk.WRITE) {
                    inside.complete(Unit)
                    CompletableDeferred<Unit>().await()
                }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val provider = FakeLiveProvider()
            val session =
                LiveSession(
                    scope,
                    LiveParts(provider, hands(tool), FakePlayer()),
                    LiveSetup("", listOf(tool(tool.name))),
                    System::currentTimeMillis,
                )
            try {
                session.start()
                withTimeout(WAIT_MS) { session.view.first { it.phase == LivePhase.LIVE } }
                provider.link.say(call("1", tool.name))
                center.resolve(card().id, allow = true)
                withTimeout(WAIT_MS) { inside.await() }
                session.takeOver()
                withTimeout(WAIT_MS) { while (provider.link.results().isEmpty()) delay(5) }
                assertEquals(Effect.UNKNOWN, provider.link.results().single().effect)
                assertTrue(gate.paused.value)

                session.handBack()
                provider.link.say(call("2", tool.name))
                val repeat = card()
                assertEquals("the repeat is asked first", 1, tool.ran)
                center.resolve(repeat.id, allow = false)
            } finally {
                session.end()
                withTimeout(WAIT_MS) { session.view.first { it.phase == LivePhase.ENDED } }
                scope.cancel()
            }
            assertFalse(gate.paused.value)
        }

    @Test
    fun `only the talk on the phone's own voice opens the desk and stop everything ends it`() {
        val root = File("src/main/java/dev/clavent")
        val sources = root.walk().filter { it.extension == "kt" && it.name != "LiveDesk.kt" }
        val callers = sources.filter { "LiveDesk.open" in it.readText() }
        assertEquals(listOf("LiveTalk.kt"), callers.map { it.name }.toList())
        val app = sourceText("src/main/java/dev/clavent/ClaventApp.kt")
        val stop = app.substringAfter("fun stopEverything() {").substringBefore("}")
        assertTrue(stop.contains("LiveDesk.stop()"))
    }

    private companion object {
        /** Long enough for a cold start on a busy machine; a real hang still fails. */
        const val WAIT_MS = 30_000L
    }
}
