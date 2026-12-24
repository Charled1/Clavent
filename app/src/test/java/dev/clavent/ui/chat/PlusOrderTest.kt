package dev.clavent.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class PlusOrderTest {
    private val base = listOf("camera", "photos", "files", "clipboard", "lists", "saved", "skills", "templates")

    @Test
    fun `with no use the design order stays`() {
        assertEquals(base, PlusOrder.order(base, emptyMap()))
    }

    @Test
    fun `the most used come first, ties keep the design order`() {
        val out = PlusOrder.order(base, mapOf("templates" to 5, "files" to 2, "saved" to 2))
        assertEquals(listOf("templates", "files", "saved", "camera", "photos", "clipboard", "lists", "skills"), out)
    }

    @Test
    fun `counts for tiles that no longer exist are ignored`() {
        assertEquals(base, PlusOrder.order(base, mapOf("gone" to 9)))
    }

    @Test
    fun `counts round-trip through storage`() {
        val c = mapOf("files" to 3, "camera" to 1)
        assertEquals(c, PlusOrder.decode(PlusOrder.encode(c)))
        assertEquals(emptyMap<String, Int>(), PlusOrder.decode("x"))
    }
}
