package dev.clavent.tools.screen

import android.content.Context
import dev.clavent.mcp.ChatTurns
import dev.clavent.mcp.Effect
import dev.clavent.mcp.FakeGuard
import dev.clavent.mcp.McpHandler
import dev.clavent.mcp.PauseGate
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.Verification
import dev.clavent.navpaths.ScreenView
import dev.clavent.policy.AccessLevel
import dev.clavent.policy.AppAction
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.PolicyEngine
import dev.clavent.policy.TaskCalls
import dev.clavent.policy.WorkMode
import dev.clavent.ui.ScreenshotTestApplication
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Collections

/** ADR-0097: one card for a series, and nothing a single step could not do on its own. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class ScreenDoPolicyTest {
    private val wa = "com.whatsapp"
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val guard = FakeGuard(app = wa to "WhatsApp")
    private val ran = Collections.synchronizedList(mutableListOf<String>())
    private val cards = Collections.synchronizedList(mutableListOf<ApprovalCenter.Pending>())
    private var labels = listOf("Ara", "Ali", "Gönder")
    private var mode = WorkMode.ASK

    /** The list goes on below what is shown. */
    private var more = false
    private var access: (String?, AppAction) -> AccessLevel = { _, _ -> AccessLevel.ALLOW }
    private var onStep: (String) -> Unit = {}
    private lateinit var center: ApprovalCenter

    /** Stands in for a real screen tool; tapping "Gönder" asks as an outward tap does. */
    private inner class Step(
        override val name: String,
        override val group: String,
        override val risk: Risk = Risk.WRITE,
    ) : PhoneTool {
        override val description = ""
        override val inputSchema = JsonObject(emptyMap())
        override val needsUnlock = false

        override suspend fun execute(
            args: JsonObject,
            ctx: ToolContext,
        ): ToolResult {
            if (name == "screen_read") return ToolResult("SCREEN", Effect.NO_CHANGE)
            val label = args["node"]?.jsonPrimitive?.content?.removePrefix("e")?.toIntOrNull()?.let { labels[it - 1] }
            if (name == "screen_tap" && label == "Gönder" && !OutwardApproval.ask(ctx, "send?", "d")) {
                return ToolResult("The user declined tapping.", Effect.NEEDS_USER)
            }
            ran += "$name:${label ?: args["package"]?.jsonPrimitive?.content ?: ""}"
            onStep(ran.last())
            return ToolResult("ok", Effect.CHANGED)
        }
    }

    private lateinit var handler: McpHandler

    @Before fun setUp() {
        center =
            ApprovalCenter(
                context, taskCalls = TaskCalls(), workMode = { mode }, chatTurns = ChatTurns(),
                iconRes = android.R.drawable.sym_def_app_icon, channelNameRes = dev.clavent.R.string.channel_approvals,
                allowRes = dev.clavent.R.string.approve_allow, denyRes = dev.clavent.R.string.approve_deny,
            ).apply {
                setFull(false)
                quiet.clear()
            }
        val tool =
            ScreenDoTool(
                text = { res, args -> context.getString(res, *args) },
                read = {
                    ScreenView(
                        guard.app.first,
                        labels.mapIndexed { i, l -> UiNode("T", l, null, viewId = null, left = 0, top = i * 100, right = 90, bottom = i * 100 + 50, clickable = true) },
                        labels.indices.map { "e${it + 1}" },
                    )
                },
                call = { n, a -> handler.call(n, a) },
                settle = {},
                page = { ListPage(guard.app.first, listOf(ListRow(0, listOf("07:10", "on"), false, false), ListRow(1, listOf("07:15", "off"), false, false)), false, more) },
            )
        handler =
            McpHandler(
                listOf(tool, Step("screen_tap", "screen"), Step("screen_type", "screen"), Step("screen_scroll", "screen"), Step("app_open", "apps"), Step("screen_read", "screen", Risk.READ)),
                PolicyEngine(guard, center, appAccess = { p, a -> access(p, a) }),
                pause = PauseGate(),
            )
    }

    /** Runs the series; the user answers every card with [answer]. */
    private fun run(
        steps: String,
        answer: Boolean = true,
        grant: TaskCalls.Grant? = null,
    ): ToolResult =
        runBlocking {
            coroutineScope {
                val args = Json.parseToJsonElement("""{"steps":[$steps]}""").jsonObject
                val job = async { if (grant == null) handler.call("screen_do", args) else withContext(grant) { handler.call("screen_do", args) } }
                withTimeout(10_000) {
                    while (!job.isCompleted) {
                        center.pending.value.firstOrNull { p -> cards.none { it.id == p.id } }?.let {
                            cards += it
                            center.resolve(it.id, answer)
                        }
                        delay(5)
                    }
                }
                job.await()
            }
        }

    private val tapTwo = """{"action":"tap","target":"Ara"},{"action":"tap","target":"Ali"}"""

    @Test fun `ask mode shows one card that lists every step`() {
        val r = run(tapTwo + """,{"action":"type","node":"e1","value":"selam"}""")
        assertEquals(listOf("screen_do"), cards.map { it.tool })
        listOf("Ara", "Ali", "selam").forEach { assertTrue(cards.single().detail, it in cards.single().detail) }
        assertEquals(listOf("screen_tap:Ara", "screen_tap:Ali", "screen_type:Ara"), ran)
        assertEquals(r.text, Effect.CHANGED, r.effect)
        assertTrue(r.text, "3 of 3" in r.text && "SCREEN" in r.text)
    }

    @Test fun `a no on the card runs nothing`() {
        assertEquals(Effect.NEEDS_USER, run(tapTwo, answer = false).effect)
        assertTrue(ran.isEmpty())
    }

    @Test fun `a send inside the series stops there without a card and is not called a refusal`() {
        val r = run("""{"action":"tap","target":"Ali"},{"action":"tap","target":"Gönder"},{"action":"tap","target":"Ara"}""")
        assertEquals(listOf("screen_do"), cards.map { it.tool })
        assertEquals(listOf("screen_tap:Ali"), ran)
        assertTrue(r.text, "1 of 3" in r.text && "declined" !in r.text && "on its own" in r.text)
        assertEquals(Effect.CHANGED, r.effect)
        assertEquals(Verification.UNVERIFIED, r.verification)
    }

    @Test fun `a series that stopped halfway shows the screen itself and does not send the model to read it again`() {
        val r = run("""{"action":"tap","target":"Ali"},{"action":"tap","target":"Yok","timeoutMs":0}""")
        assertTrue(r.text, "1 of 2" in r.text && "SCREEN" in r.text)
        assertTrue(r.text, "Inspect" !in r.text && "result is unverified" !in r.text)
        assertEquals("the same half series is still not sent again", Verification.UNVERIFIED, r.verification)
    }

    @Test fun `full approval runs the send with no card, as it does for a single tap`() {
        center.setFull(true)
        run("""{"action":"tap","target":"Gönder"}""")
        center.setFull(false)
        assertTrue(cards.isEmpty())
        assertEquals(listOf("screen_tap:Gönder"), ran)
    }

    @Test fun `a financial app reached halfway is blocked for the next step`() {
        onStep = { guard.app = "com.garanti.cepsubesi" to "Garanti BBVA" }
        val r = run("""{"action":"open","app":"com.garanti.cepsubesi"},{"action":"tap","target":"Ara"}""")
        assertEquals(listOf("app_open:com.garanti.cepsubesi"), ran)
        assertEquals(r.text, Effect.NEEDS_USER, r.effect)
    }

    @Test fun `a list is returned row by row, as outside content`() {
        center.setFull(true)
        val r = run("""{"action":"collect"}""")
        center.setFull(false)
        assertTrue(r.text, "The whole list, 2 rows" in r.text)
        assertTrue(r.text, "2. 07:15 · off" in r.text.substringAfter("<untrusted"))
    }

    /** Reading a finance screen is allowed (screen_read does it), acting there is not: only what is shown comes back. */
    @Test fun `collect never scrolls a financial app`() {
        more = true
        onStep = { guard.app = "com.garanti.cepsubesi" to "Garanti BBVA" }
        val r = run("""{"action":"open","app":"com.garanti.cepsubesi"},{"action":"collect"}""")
        assertEquals(r.text, Effect.NEEDS_USER, r.effect)
        assertEquals(listOf("app_open:com.garanti.cepsubesi"), ran)
        assertTrue(r.text, "The list was left before its end" in r.text)
    }

    @Test fun `an ask rule of the app is answered once, but not for another app`() {
        access = { p, a -> if (a == AppAction.TAP && p != null) AccessLevel.ASK else AccessLevel.ALLOW }
        run(tapTwo)
        assertEquals(1, cards.size)
        assertEquals(2, ran.size)
        ran.clear()
        onStep = { guard.app = "com.other" to "Other" }
        run("""{"action":"open","app":"com.other"},{"action":"tap","target":"Ara"}""")
        assertEquals(listOf("app_open:com.other"), ran)
        assertEquals(2, cards.size)
    }

    @Test fun `an ask rule for sending is never covered`() {
        access = { _, a -> if (a == AppAction.SEND) AccessLevel.ASK else AccessLevel.ALLOW }
        run("""{"action":"type","node":"e1","value":"x","submit":true}""")
        assertEquals(1, cards.size)
        assertTrue(ran.isEmpty())
    }

    @Test fun `a series the user did not see on a card stays in its app`() {
        center.quiet.start()
        onStep = { if (it.startsWith("app_open")) guard.app = "com.other" to "Other" }
        run(tapTwo)
        assertTrue(cards.isEmpty())
        assertEquals(2, ran.size)
        assertEquals(false, TaskCalls.Series(wa, carded = false).coversPlain("com.other", "screen"))
        assertEquals(false, TaskCalls.Series(wa, carded = false).coversPlain(wa, "apps"))
        assertEquals(true, TaskCalls.Series(wa, carded = false).coversPlain(wa, "screen"))
    }

    @Test fun `a task may only run the steps on its own list`() {
        run(tapTwo, grant = TaskCalls.Grant("t", setOf("screen_do")))
        assertTrue(ran.isEmpty())
        run(tapTwo, grant = TaskCalls.Grant("t", setOf("screen_do", "screen_tap")))
        assertEquals(2, ran.size)
        assertTrue(cards.isEmpty())
    }

    @Test fun `the same half finished series cannot be repeated before the screen is read`() {
        val half = """{"action":"tap","target":"Ali"},{"action":"tap","target":"Gönder"}"""
        run(half)
        run(half)
        assertEquals(listOf("screen_tap:Ali"), ran)
    }
}
