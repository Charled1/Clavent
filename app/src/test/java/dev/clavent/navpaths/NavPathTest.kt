package dev.clavent.navpaths

import dev.clavent.tools.screen.UiNode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Route model and codec (plan 2026-11-27-nav-paths Task 1). */
class NavPathTest {
    private val steps =
        listOf(
            NavStep(StepKind.LAUNCH, "com.whatsapp"),
            NavStep(StepKind.TAP, "com.whatsapp", Target("com.whatsapp:id/contact", "android.widget.TextView", "Ali")),
            NavStep(StepKind.TYPE, "com.whatsapp", Target("com.whatsapp:id/entry", "android.widget.EditText", null)),
        )

    private fun node(
        text: String?,
        desc: String? = null,
        viewId: String? = "com.whatsapp:id/contact",
    ) = UiNode("android.widget.TextView", text, desc, viewId = viewId, left = 0, top = 0, right = 1, bottom = 1)

    @Test
    fun `steps round-trip through json`() {
        assertEquals(steps, NavPathCodec.decode(NavPathCodec.encode(steps)))
    }

    @Test
    fun `typing step carries no text`() {
        val typed = Json.parseToJsonElement(NavPathCodec.encode(steps)).jsonArray[2].jsonObject
        assertTrue(typed.keys.all { it in setOf("kind", "pkg", "target") })
    }

    @Test
    fun `target needs an id or a label`() {
        assertFalse(Target(null, "android.widget.ImageView", null).recordable)
        assertTrue(Target("x:id/y", "android.widget.ImageView", null).recordable)
        assertTrue(Target(null, "android.widget.ImageView", "Send").recordable)
    }

    @Test
    fun `target matches by class, id and label`() {
        val t = Target("com.whatsapp:id/contact", "android.widget.TextView", "Ali")
        assertTrue(t.matches(node("Ali")))
        assertFalse(t.matches(node("Ayşe")))
        assertTrue(Target("com.whatsapp:id/contact", "android.widget.TextView", "Send").matches(node(" ", desc = "Send")))
        assertEquals(t, Target.of(node("Ali")))
    }

    @Test
    fun `labels name the tapped elements`() {
        val p = NavPath(pkg = "com.whatsapp", request = "r", steps = steps, createdAt = 0, lastUsedAt = 0)
        assertEquals(listOf("Ali"), p.labels())
        assertTrue(p.endsInTyping)
        assertTrue(p.sameSteps(p.copy(id = 9, request = "other")))
    }
}
