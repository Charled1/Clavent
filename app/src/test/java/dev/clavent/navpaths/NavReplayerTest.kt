package dev.clavent.navpaths

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolResult
import dev.clavent.tools.screen.UiNode
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Replay rules of spec 2026-11-27-nav-paths-design §5.3 (plan Task 4, Review Focus 1 and 2). */
class NavReplayerTest {
    private val wa = "com.whatsapp"

    private fun node(
        text: String,
        viewId: String? = null,
    ) = UiNode("android.widget.TextView", text, null, viewId = viewId, left = 0, top = 0, right = 1, bottom = 1, clickable = true)

    private fun view(
        vararg labels: String,
        pkg: String = wa,
    ) = ScreenView(pkg, labels.map { node(it) }, labels.indices.map { "e${it + 1}" })

    private fun tap(label: String) = NavStep(StepKind.TAP, wa, Target(null, "android.widget.TextView", label))

    private fun path(vararg steps: NavStep) = NavPath(1, wa, "open Ali", steps.toList(), 0, 0)

    @Test fun sameLabelOnChangedScreenCannotRun() =
        runBlocking {
            fun screen(element: String) = ScreenView(wa, listOf(node("Open"), node("anchor", element)), listOf("e1", "e2"))
            val first = screen("list")
            val recorded = path(tap("Open").copy(beforeScreen = screenKey(first.nodes)))
            assertEquals(StopReason.SCREEN_DIFFERS, replayer(listOf(screen("checkout"))).replay(recorded).stop)
            assertTrue(calls.isEmpty())
            assertEquals(StopReason.END, replayer(listOf(first)).replay(recorded).stop)
            assertEquals(1, calls.size)
        }

    private val calls = mutableListOf<Pair<String, JsonObject>>()

    private fun replayer(
        views: List<ScreenView?>,
        effect: Effect = Effect.CHANGED,
        needsApproval: (UiNode) -> Boolean = { false },
        now: () -> Long = { 0L },
    ): NavReplayer {
        var i = 0
        return NavReplayer(
            read = { views[minOf(i++, views.lastIndex)] },
            call = { n, a ->
                calls += n to a
                ToolResult("ok", effect)
            },
            needsApproval = needsApproval,
            now = now,
        )
    }

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.content

    @Test
    fun `replays until the typing step`() =
        runBlocking {
            val p = path(NavStep(StepKind.LAUNCH, wa), tap("Ali"), NavStep(StepKind.TYPE, wa))
            val o = replayer(listOf(view("Chats"), view("Chats", "Bora", "Ali"))).replay(p)
            assertEquals(ReplayOutcome(2, 3, StopReason.TYPING, listOf("Ali")), o)
            assertEquals(listOf("app_open", "screen_tap"), calls.map { it.first })
            assertEquals(wa, calls[0].second.s("package"))
            assertEquals("e3", calls[1].second.s("node"))
        }

    @Test
    fun `missing target stops with screen_differs`() =
        runBlocking {
            val o = replayer(listOf(view("Rate this app", "Later"))).replay(path(tap("Chats"), tap("Ali")))
            assertEquals(StopReason.SCREEN_DIFFERS, o.stop)
            assertEquals(0, o.done)
            assertTrue(calls.isEmpty())
        }

    @Test
    fun `ambiguous target stops`() =
        runBlocking {
            val o = replayer(listOf(view("Reply", "Reply"))).replay(path(tap("Reply"), tap("Send")))
            assertEquals(StopReason.SCREEN_DIFFERS, o.stop)
            assertTrue(calls.isEmpty())
        }

    @Test
    fun `wrong app stops`() =
        runBlocking {
            val o = replayer(listOf(view("Chats", pkg = "org.telegram.messenger"))).replay(path(tap("Chats"), tap("Ali")))
            assertEquals(StopReason.SCREEN_DIFFERS, o.stop)
            assertTrue(calls.isEmpty())
            val l = replayer(listOf(view("Home", pkg = "com.android.launcher"))).replay(path(NavStep(StepKind.LAUNCH, wa), tap("Ali")))
            assertEquals(StopReason.SCREEN_DIFFERS, l.stop)
            assertEquals(0, l.done)
        }

    @Test
    fun `approval tap is never called`() =
        runBlocking {
            val o = replayer(listOf(view("Chats", "Ali")), needsApproval = { it.text == "Ali" }).replay(path(tap("Chats"), tap("Ali")))
            assertEquals(StopReason.NEEDS_APPROVAL, o.stop)
            assertEquals(1, o.done)
            assertEquals(1, calls.size)
        }

    @Test
    fun `no effect stops`() =
        runBlocking {
            val o = replayer(listOf(view("Chats", "Ali")), effect = Effect.NO_CHANGE).replay(path(tap("Chats"), tap("Ali")))
            assertEquals(StopReason.STEP_FAILED, o.stop)
            assertEquals(0, o.done)
        }

    @Test
    fun `step and time limits`() =
        runBlocking {
            val many = (1..25).map { tap("x") }.toTypedArray()
            val o = replayer(listOf(view("x"))).replay(path(*many))
            assertEquals(ReplayOutcome(20, 25, StopReason.LIMIT, List(20) { "x" }), o)
            var t = 0L
            val timed = replayer(listOf(view("Chats", "Ali")), now = { t.also { t += 31_000 } }).replay(path(tap("Chats"), tap("Ali")))
            assertEquals(StopReason.LIMIT, timed.stop)
        }

    @Test
    fun `prefix names what was done and why it stopped`() {
        assertEquals(
            "[Clavent already did these steps for this message, from a saved route: Chats › Ali (2 of 3 steps). Stopped: typing step.\n" +
                "The phone now shows WhatsApp. They took effect: do not do them again. Read this screen and go on from it.]\n",
            handoverPrefix(ReplayOutcome(2, 3, StopReason.TYPING, listOf("Chats", "Ali")), "WhatsApp"),
        )
        assertTrue(handoverPrefix(ReplayOutcome(1, 3, StopReason.SCREEN_DIFFERS, listOf("Chats")), "WhatsApp")!!.contains("Stopped: the screen differed."))
    }

    /** User 2026-12-22: the route found the right answer, then the agent did all 13 steps over again. */
    @Test
    fun `a route that ran to its end asks for the answer, not for the work`() {
        val note = handoverPrefix(ReplayOutcome(2, 2, StopReason.END, listOf("Ayarlar", "Pil")), "Ayarlar")!!
        assertTrue(note.contains("all 2 steps"))
        assertTrue(note.contains("do not do them again"))
        assertTrue(note.contains("Read the screen once and answer from it"))
        assertTrue("only what the screen cannot show may be redone", note.contains("Repeat a step only when"))
    }

    @Test
    fun `no prefix when nothing was done`() {
        assertNull(handoverPrefix(ReplayOutcome(0, 3, StopReason.SCREEN_DIFFERS, emptyList()), "WhatsApp"))
    }
}
