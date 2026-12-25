package dev.clavent.mcp

import android.content.Context
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.PolicyEngine
import dev.clavent.policy.TaskCalls
import dev.clavent.policy.WorkMode
import dev.clavent.ui.ScreenshotTestApplication
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The model must be able to tell that the user approved a call on its approval card, so it does not ask again
 * or claim it never asked. Calls a mode or the quiet window answered without a card carry no such note.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class McpHandlerApprovalNoteTest {
    private fun center(workMode: () -> WorkMode = { WorkMode.ASK }): ApprovalCenter {
        val ctx: Context = RuntimeEnvironment.getApplication()
        return ApprovalCenter(
            ctx,
            taskCalls = TaskCalls(),
            workMode = workMode,
            chatTurns = ChatTurns(),
            iconRes = android.R.drawable.sym_def_app_icon,
            channelNameRes = dev.clavent.R.string.channel_approvals,
            allowRes = dev.clavent.R.string.approve_allow,
            denyRes = dev.clavent.R.string.approve_deny,
        ).apply {
            setFull(false)
            quiet.clear()
        }
    }

    private fun handler(
        center: ApprovalCenter,
        tool: FakeTool,
    ) = McpHandler(listOf(tool), PolicyEngine(FakeGuard(), center), pause = PauseGate())

    private suspend fun call(
        handler: McpHandler,
        name: String,
    ): String {
        val msg = """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"$name","arguments":{}}}"""
        val r = handler.handle(Json.parseToJsonElement(msg))!!.jsonObject["result"]!!.jsonObject
        return r["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
    }

    private suspend fun callWithCard(
        center: ApprovalCenter,
        handler: McpHandler,
        name: String,
        allow: Boolean,
    ): String =
        coroutineScope {
            val job = async { call(handler, name) }
            withTimeout(5_000) { while (center.pending.value.isEmpty()) delay(10) }
            val p = center.pending.value.single()
            center.resolve(p.id, allow)
            withTimeout(5_000) { job.await() }
        }

    @Test
    fun `card approval adds the user approved note outside the untrusted wrapper`() =
        runBlocking {
            val center = center()
            val tool = FakeTool("fake_write", untrusted("notifications", "hello"))
            val text = callWithCard(center, handler(center, tool), "fake_write", allow = true)
            assertTrue(tool.executed)
            assertTrue(text.contains("</untrusted>\n\n[user approved this action]\n\neffect: CHANGED"))
            assertTrue(text.endsWith("effect: CHANGED"))
        }

    @Test
    fun `auto-allowed by autonomous mode carries no note`() =
        runBlocking {
            val center = center { WorkMode.AUTONOMOUS }
            val tool = FakeTool("brightness_set", "ran")
            val text = call(handler(center, tool), "brightness_set")
            assertTrue(tool.executed)
            assertFalse(text.contains("[user approved this action]"))
        }

    @Test
    fun `quiet window carries no note`() =
        runBlocking {
            val center = center()
            center.quiet.start()
            val tool = FakeTool("screen_tap", "ran")
            val text = call(handler(center, tool), "screen_tap")
            assertTrue(tool.executed)
            assertTrue(center.pending.value.isEmpty())
            assertFalse(text.contains("[user approved this action]"))
        }

    @Test
    fun `card denial carries no note and does not run`() =
        runBlocking {
            val center = center()
            val tool = FakeTool("fake_write", "ran")
            val text = callWithCard(center, handler(center, tool), "fake_write", allow = false)
            assertFalse(tool.executed)
            assertFalse(text.contains("[user approved this action]"))
            assertTrue(text.contains("declined"))
        }

    @Test
    fun `connector untrusted step shows no card in full approval`() =
        runBlocking {
            val center = center().apply { timeoutMs = 300 }
            val tool = FakeTool("fake_write", "ran")
            val handler = handler(center, tool)
            center.setFull(true)
            try {
                assertTrue(handler.askUntrustedStep("fake_write", JsonObject(emptyMap())))
                assertTrue("no card was shown", center.pending.value.isEmpty())
            } finally {
                center.setFull(false)
            }
            // Unknown and dangerous steps still refuse without a card in every mode.
            assertFalse(handler.askUntrustedStep("no_such_tool", JsonObject(emptyMap())))
        }

    private class FakeTool(
        override val name: String,
        private val text: String,
    ) : PhoneTool {
        override val description = "test\nPolicy: test."
        override val inputSchema = JsonObject(emptyMap())
        override val risk = Risk.WRITE
        override val needsUnlock = false
        override val group = "test"

        @Volatile var executed = false
            private set

        override suspend fun execute(
            args: JsonObject,
            ctx: ToolContext,
        ): ToolResult {
            executed = true
            return ToolResult(text, Effect.CHANGED)
        }
    }
}
