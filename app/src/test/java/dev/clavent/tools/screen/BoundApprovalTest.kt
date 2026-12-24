package dev.clavent.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BoundApprovalTest {
    private fun node(
        text: String?,
        left: Int,
        top: Int,
        id: String? = "com.whatsapp:id/send",
        cls: String = "android.widget.Button",
    ) = UiNode(cls, text, null, viewId = id, left = left, top = top, right = left + 100, bottom = top + 80, clickable = true)

    private val send = node("Gönder", 900, 2000)
    private val other = node("Sil", 900, 1800, id = "com.whatsapp:id/delete")

    @Test
    fun `same app, same element in place - tap the fresh node`() {
        val bound = BoundApproval.bind("com.whatsapp", send, null, null)
        val result = BoundApproval.recheck(bound, "com.whatsapp", listOf(other, send))
        assertEquals(BoundApproval.Recheck.Same(1), result)
    }

    @Test
    fun `element moved a little (keyboard, banner) still counts`() {
        val bound = BoundApproval.bind("com.whatsapp", send, null, null)
        val moved = node("Gönder", 900, 2030)
        assertEquals(BoundApproval.Recheck.Same(0), BoundApproval.recheck(bound, "com.whatsapp", listOf(moved)))
    }

    @Test
    fun `another app came to the front - nothing is tapped`() {
        val bound = BoundApproval.bind("com.whatsapp", send, null, null)
        val result = BoundApproval.recheck(bound, "com.android.chrome", listOf(send))
        assertTrue(result is BoundApproval.Recheck.Changed)
    }

    @Test
    fun `the approved element is gone - nothing is tapped`() {
        val bound = BoundApproval.bind("com.whatsapp", send, null, null)
        assertTrue(BoundApproval.recheck(bound, "com.whatsapp", listOf(other)) is BoundApproval.Recheck.Changed)
    }

    @Test
    fun `the label changed under the same id - nothing is tapped`() {
        val bound = BoundApproval.bind("com.whatsapp", send, null, null)
        val relabelled = node("Herkese gönder", 900, 2000)
        assertTrue(BoundApproval.recheck(bound, "com.whatsapp", listOf(relabelled)) is BoundApproval.Recheck.Changed)
    }

    @Test
    fun `the element jumped far (list scrolled) - nothing is tapped`() {
        val bound = BoundApproval.bind("com.whatsapp", send, null, null)
        val far = node("Gönder", 900, 900)
        assertTrue(BoundApproval.recheck(bound, "com.whatsapp", listOf(far)) is BoundApproval.Recheck.Changed)
    }

    @Test
    fun `coordinate tap - the same element under the point`() {
        val bound = BoundApproval.bind("com.whatsapp", null, 950, 2040, listOf(send))
        assertEquals(BoundApproval.Recheck.Same(null), BoundApproval.recheck(bound, "com.whatsapp", listOf(other, send)))
    }

    @Test
    fun `coordinate tap - a different element is under the point now`() {
        val bound = BoundApproval.bind("com.whatsapp", null, 950, 2040, listOf(send))
        val swapped = node("Sil", 900, 2000, id = "com.whatsapp:id/delete")
        assertTrue(BoundApproval.recheck(bound, "com.whatsapp", listOf(swapped)) is BoundApproval.Recheck.Changed)
    }

    @Test
    fun `coordinate tap on canvas (no node before or after) - same app is enough`() {
        val bound = BoundApproval.bind("com.game", null, 500, 500, emptyList())
        assertEquals(BoundApproval.Recheck.Same(null), BoundApproval.recheck(bound, "com.game", emptyList()))
    }

    @Test
    fun `typing then sending - the field must still be there`() {
        val field = node(null, 0, 1900, id = "com.whatsapp:id/entry", cls = "android.widget.EditText").copy(editable = true, hint = "Mesaj")
        val bound = BoundApproval.bind("com.whatsapp", field, null, null)
        assertEquals(BoundApproval.Recheck.Same(0), BoundApproval.recheck(bound, "com.whatsapp", listOf(field.copy(text = "eski taslak"))))
        assertTrue(BoundApproval.recheck(bound, "com.whatsapp", listOf(send)) is BoundApproval.Recheck.Changed)
    }

    @Test
    fun `each change says why, for the notice`() {
        val bound = BoundApproval.bind("com.whatsapp", send, null, null)
        val app = BoundApproval.recheck(bound, "com.android.chrome", listOf(send)) as BoundApproval.Recheck.Changed
        assertEquals(ScreenChange.Why.OTHER_APP, app.why)
        assertEquals("com.android.chrome", app.pkg)
        val gone = BoundApproval.recheck(bound, "com.whatsapp", listOf(other)) as BoundApproval.Recheck.Changed
        assertEquals(ScreenChange.Why.GONE, gone.why)
        val point = BoundApproval.bind("com.whatsapp", null, 950, 2040, listOf(send))
        val different = BoundApproval.recheck(point, "com.whatsapp", listOf(other.copy(top = 2000, bottom = 2080))) as BoundApproval.Recheck.Changed
        assertEquals(ScreenChange.Why.DIFFERENT, different.why)
    }
}
