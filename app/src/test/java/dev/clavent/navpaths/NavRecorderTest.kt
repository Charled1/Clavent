package dev.clavent.navpaths

import dev.clavent.decision.DecisionRules
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolResult
import dev.clavent.tools.screen.UiNode
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Recording rules of spec 2026-11-27-nav-paths-design §5.1 (plan Task 2). */
class NavRecorderTest {
    private val rec = NavRecorder({ DecisionRules.sensitive(it, null) }, now = { 1000L })
    private val wa = "com.whatsapp"

    private fun node(
        text: String?,
        viewId: String? = "$wa:id/x",
        cls: String = "android.widget.TextView",
    ) = UiNode(cls, text, null, viewId = viewId, left = 0, top = 0, right = 1, bottom = 1)

    private fun args(vararg kv: Pair<String, Any>) =
        JsonObject(kv.associate { (k, v) -> k to if (v is Boolean) JsonPrimitive(v) else JsonPrimitive(v.toString()) })

    private fun ok(effect: Effect = Effect.CHANGED) = ToolResult("done", effect)

    private fun launch(inTask: Boolean = false) = rec.onCall("app_open", args("package" to wa), ok(Effect.SWITCHED_APP), inTask, false, null, wa)

    private fun tap(
        label: String?,
        pkg: String = wa,
        effect: Effect = Effect.CHANGED,
        inTask: Boolean = false,
        refused: Boolean = false,
        viewId: String? = "$wa:id/x",
    ) = rec.onCall("screen_tap", args("node" to "e1"), ok(effect), inTask, refused, pkg to node(label, viewId), pkg)

    @Test
    fun `launch and two taps make a three-step route`() {
        rec.begin("open Ali's chat on WhatsApp")
        launch()
        tap("Chats")
        tap("Ali")
        val p = rec.finish(true)!!
        assertEquals(listOf(StepKind.LAUNCH, StepKind.TAP, StepKind.TAP), p.steps.map { it.kind })
        assertEquals(wa, p.pkg)
        assertEquals("open Ali's chat on WhatsApp", p.request)
        assertFalse(rec.recording)
    }

    @Test
    fun `steps after typing are not kept and no text is stored`() {
        rec.begin("write to Ali")
        tap("Chats")
        tap("Ali")
        rec.onCall("screen_type", args("text" to "merhaba"), ok(), false, false, wa to node(null, "$wa:id/entry", "android.widget.EditText"), wa)
        tap("Send")
        val p = rec.finish(true)!!
        assertEquals(listOf(StepKind.TAP, StepKind.TAP, StepKind.TYPE), p.steps.map { it.kind })
        assertFalse(NavPathCodec.encode(p.steps).contains("merhaba"))
    }

    /** User 2026-12-22: "48 x 17 + 6" replayed the keys of "125 / 5". Keys of a keypad are input, like typed text. */
    @Test
    fun `number keys count as typing and are never stored`() {
        rec.begin("125 bölü 5 hesapla")
        launch()
        tap("temizle")
        listOf("1", "2", "5", "bölme", "5", "eşittir").forEach { tap(it) }
        val p = rec.finish(true)!!
        assertEquals(listOf(StepKind.LAUNCH, StepKind.TAP, StepKind.TYPE), p.steps.map { it.kind })
        assertEquals(listOf("temizle"), p.labels())
    }

    @Test
    fun `a time or a day picked in a list is input too`() {
        listOf("07:15", "24").forEach { value ->
            rec.begin("alarm")
            launch()
            tap("Alarm")
            tap(value)
            assertFalse(value, NavPathCodec.encode(rec.finish(true)!!.steps).contains(value))
        }
    }

    @Test
    fun `password fill breaks the route`() {
        rec.begin("log in to the app")
        launch()
        tap("Log in")
        rec.onCall("password_fill", args(), ok(), false, false, null, wa)
        tap("Continue")
        assertNull(rec.finish(true))
    }

    @Test
    fun `a tap on an element without id or label breaks the route`() {
        rec.begin("x")
        tap("Chats")
        tap(null, viewId = null)
        assertNull(rec.finish(true))
    }

    @Test
    fun `sensitive app breaks the route`() {
        rec.begin("x")
        tap("Vault", pkg = "com.x8bit.bitwarden")
        tap("Item", pkg = "com.x8bit.bitwarden")
        assertNull(rec.finish(true))
    }

    @Test
    fun `task calls are not recorded`() {
        rec.begin("x")
        tap("Chats")
        launch(inTask = true)
        tap("Other", inTask = true)
        tap("Ali")
        assertEquals(listOf("Chats", "Ali"), rec.finish(true)!!.labels())
    }

    @Test
    fun `failed, stopped or no-change turns save nothing`() {
        rec.begin("x")
        tap("Chats")
        tap("Ali")
        assertNull(rec.finish(false))
        rec.begin("x")
        tap("Chats")
        tap("Ali", effect = Effect.NO_CHANGE)
        assertNull(rec.finish(true))
        rec.begin("x")
        tap("Chats")
        tap("Ali", refused = true)
        assertNull(rec.finish(true))
    }

    @Test
    fun `deep links break the route`() {
        rec.begin("x")
        rec.onCall("app_open", args("uri" to "https://wa.me/905"), ok(Effect.SWITCHED_APP), false, false, null, wa)
        tap("Ali")
        assertNull(rec.finish(true))
    }

    @Test
    fun `one step is not a route`() {
        rec.begin("x")
        tap("Chats")
        assertNull(rec.finish(true))
    }

    @Test
    fun `nothing is recorded outside a turn and reads are ignored`() {
        tap("Chats")
        rec.begin("x")
        rec.onCall("screen_read", JsonObject(emptyMap()), ok(Effect.NO_CHANGE), false, false, null, wa)
        tap("Chats")
        tap("Ali")
        assertEquals(listOf("Chats", "Ali"), rec.finish(true)?.labels())
    }

    @Test
    fun `text already in a field is never stored`() {
        val draft = UiNode("android.widget.EditText", "taslak mesaj", null, viewId = "$wa:id/entry", left = 0, top = 0, right = 1, bottom = 1, editable = true)
        rec.begin("x")
        tap("Chats")
        rec.onCall("screen_tap", args("node" to "e5"), ok(), false, false, wa to draft, wa)
        rec.onCall("screen_type", args("text" to "merhaba"), ok(), false, false, wa to draft, wa)
        val p = rec.finish(true)!!
        assertFalse(NavPathCodec.encode(p.steps).contains("taslak"))
        assertEquals("$wa:id/entry", p.steps[1].target?.viewId)
    }
}
