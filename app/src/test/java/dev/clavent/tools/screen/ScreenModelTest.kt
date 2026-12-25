package dev.clavent.tools.screen

import dev.clavent.policy.Hardline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ScreenModelTest {
    private fun node(
        text: String?,
        top: Int = 0,
        viewId: String? = null,
        clickable: Boolean = true,
    ) = UiNode("android.widget.Button", text, null, null, viewId, 0, top, 100, top + 50, clickable = clickable)

    @Test fun `ids stay stable for unchanged elements and new ones get new ids`() {
        val t = IdTable()
        val first = t.assign("com.whatsapp", listOf(node("A"), node("B", 60)))
        val second = t.assign("com.whatsapp", listOf(node("C", 120), node("B", 60), node("A")))
        assertEquals(listOf("e1", "e2"), first)
        assertEquals(listOf("e3", "e2", "e1"), second)
    }

    /** O-7: shared IdTable must be safe under concurrent MCP calls. */
    @Test fun `concurrent assigns agree on ids`() {
        val table = IdTable()
        val nodes = (0 until 50).map { node("S$it", top = it * 60) }
        val threads = 8
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val results = Collections.synchronizedList(mutableListOf<List<String>>())
        val futures =
            (0 until threads).map {
                pool.submit {
                    start.await()
                    results += table.assign("com.x", nodes)
                }
            }
        start.countDown()
        futures.forEach { it.get(30, TimeUnit.SECONDS) }
        pool.shutdown()
        assertEquals(threads, results.size)
        val first = results.first()
        results.forEach { assertEquals(first, it) }
        assertEquals(50, first.toSet().size)
    }

    @Test fun `ids reset when the app changes`() {
        val t = IdTable()
        t.assign("com.a", listOf(node("A"), node("B", 60)))
        assertEquals(listOf("e1"), t.assign("com.b", listOf(node("X"))))
    }

    @Test fun `line format names type, label, id, flags and center`() {
        val n = UiNode("android.widget.ImageButton", null, "Gönder", null, "com.whatsapp:id/send", 900, 2000, 1000, 2100, clickable = true)
        assertEquals("[e7] ImageButton (Gönder) #send {click} @950,2050", ScreenRender.line("e7", n))
    }

    @Test fun `passwords are masked and hints shown for empty fields`() {
        val pw = UiNode("android.widget.EditText", "hunter2", null, null, null, 0, 0, 10, 10, editable = true, password = true)
        assertTrue(ScreenRender.line("e1", pw).contains("\"••••\""))
        val empty = UiNode("android.widget.EditText", null, null, "Mesaj", null, 0, 0, 10, 10, editable = true)
        assertTrue(ScreenRender.line("e2", empty).contains("hint=\"Mesaj\""))
    }

    @Test fun `fingerprint changes with content`() {
        val a = ScreenRender.fingerprint("p", listOf(node("A")))
        assertEquals(a, ScreenRender.fingerprint("p", listOf(node("A"))))
        assertNotEquals(a, ScreenRender.fingerprint("p", listOf(node("B"))))
    }

    @Test fun `filled password fields are masked in later reads`() {
        val filled =
            UiNode(
                "android.widget.EditText",
                "hunter2-secret",
                "hunter2-secret",
                null,
                "com.example:id/login_password",
                0,
                0,
                100,
                50,
                editable = true,
            )
        val other = node("Visible", top = 60)
        val masked =
            maskFilledPasswordFields(
                "com.example",
                listOf(filled, other),
                setOf("com.example" to "com.example:id/login_password"),
            )
        assertEquals(true, masked[0].password)
        assertEquals("••••", masked[0].text)
        assertEquals(null, masked[0].desc)
        assertEquals(other, masked[1])
        assertTrue(ScreenRender.line("e1", masked[0]).contains("\"••••\""))
        assertFalse(ScreenRender.line("e1", masked[0]).contains("hunter2"))
    }

    @Test fun `masking needs the matching package and view id`() {
        val filled =
            UiNode(
                "android.widget.EditText",
                "hunter2-secret",
                null,
                null,
                "com.example:id/login_password",
                0,
                0,
                100,
                50,
                editable = true,
            )
        val maskedFields = setOf("com.example" to "com.example:id/login_password")
        // Wrong package: untouched. No fields registered: untouched.
        assertEquals(filled, maskFilledPasswordFields("com.other", listOf(filled), maskedFields).single())
        assertEquals(filled, maskFilledPasswordFields("com.example", listOf(filled), emptySet()).single())
        assertEquals(filled, maskFilledPasswordFields(null, listOf(filled), maskedFields).single())
    }

    @Test fun `coordinate lookup finds an icon button with no label`() {
        val send =
            UiNode("android.widget.ImageButton", null, null, null, "com.whatsapp:id/send_btn", 900, 2000, 1000, 2100, clickable = true)
        assertEquals(send, nodesAt(listOf(send, node("Klavye")), 950, 2050).first())
    }

    @Test fun `bare send icon is caught by the outward check from coordinates`() {
        val send = UiNode("android.widget.ImageButton", null, null, null, "com.x:id/send_btn", 900, 2000, 1000, 2100, clickable = true)
        assertTrue(Hardline.isOutward(null, "com.x:id/send_btn"))
        assertTrue(nodesAt(listOf(send), 950, 2050).any { Hardline.isOutward(it.label, it.viewId) })
        assertFalse(nodesAt(listOf(send), 5, 5).any { Hardline.isOutward(it.label, it.viewId) })
    }

    @Test fun `innermost element comes first`() {
        val outer = UiNode("android.view.View", "Gönder", null, null, null, 0, 0, 2000, 4000, clickable = true)
        val inner = UiNode("android.widget.ImageButton", null, null, null, "com.x:id/send", 900, 2000, 1000, 2100, clickable = true)
        assertEquals(inner, nodesAt(listOf(outer, inner), 950, 2050).first())
    }
}
