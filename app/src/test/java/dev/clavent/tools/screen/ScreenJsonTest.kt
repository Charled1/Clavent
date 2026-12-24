package dev.clavent.tools.screen

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Gap list 2026-12-05 (ui_dump_json): screen_read format=json gives the same elements as structured data. */
class ScreenJsonTest {
    private val button = UiNode("android.widget.Button", "Gönder", "send", null, "com.x:id/send", 10, 20, 110, 80, clickable = true)
    private val secret = UiNode("android.widget.EditText", "hunter2", null, "Password", "com.x:id/pw", 0, 100, 300, 160, editable = true, password = true)

    @Test
    fun `an element carries its id, type, text, view id, bounds, center and flags`() {
        val o = ScreenRender.json("e3", button)
        assertEquals("e3", o["id"]!!.jsonPrimitive.content)
        assertEquals("Button", o["type"]!!.jsonPrimitive.content)
        assertEquals("Gönder", o["text"]!!.jsonPrimitive.content)
        assertEquals("send", o["desc"]!!.jsonPrimitive.content)
        assertEquals("send", o["view_id"]!!.jsonPrimitive.content)
        assertEquals(listOf(10, 20, 110, 80), o["bounds"]!!.jsonArray.map { it.jsonPrimitive.int })
        assertEquals(60, o["x"]!!.jsonPrimitive.int)
        assertEquals(listOf("click"), o["flags"]!!.jsonArray.map { it.jsonPrimitive.content })
    }

    @Test
    fun `a password field never shows its text`() {
        val o = ScreenRender.json("e4", secret)
        assertEquals("••••", o["text"]!!.jsonPrimitive.content)
        assertTrue(o["password"]!!.jsonPrimitive.boolean)
        assertEquals("Password", o["hint"]!!.jsonPrimitive.content)
    }

    @Test
    fun `the document lists the package and the elements, skipping hidden ones`() {
        val text = ScreenRender.document("com.x", listOf("e1", "e2"), listOf(button, secret), hidden = setOf(1), maxNodes = 50)
        val doc = Json.parseToJsonElement(text).jsonObject
        assertEquals("com.x", doc["package"]!!.jsonPrimitive.content)
        assertEquals(1, doc["elements"]!!.jsonArray.size)
        assertEquals(1, doc["hidden"]!!.jsonPrimitive.int)
        assertFalse(text.contains("hunter2"))
    }

    @Test
    fun `a long screen is cut at maxNodes and says how many are left`() {
        val nodes = List(5) { button.copy(text = "b$it", top = it * 100, bottom = it * 100 + 50) }
        val doc = Json.parseToJsonElement(ScreenRender.document("com.x", nodes.indices.map { "e$it" }, nodes, emptySet(), maxNodes = 3)).jsonObject
        assertEquals(3, doc["elements"]!!.jsonArray.size)
        assertEquals(2, doc["more"]!!.jsonPrimitive.int)
        assertNull(ScreenRender.json("e9", button.copy(desc = null))["desc"])
    }
}
