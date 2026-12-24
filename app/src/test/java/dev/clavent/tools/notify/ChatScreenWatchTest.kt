package dev.clavent.tools.notify

import dev.clavent.mcp.Effect
import dev.clavent.tools.screen.PhoneAccessibilityService
import dev.clavent.tools.screen.UiNode
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatScreenWatchTest {
    private fun tv(
        text: String,
        x: Int,
        y: Int,
        viewId: String = "com.whatsapp:id/message_text",
        halfWidth: Int = 50,
    ) = UiNode("android.widget.TextView", text, null, null, viewId, x - halfWidth, y - 20, x + halfWidth, y + 20)

    private val input =
        UiNode("android.widget.EditText", null, null, "Mesaj", "com.whatsapp:id/entry", 100, 2500, 1000, 2560, editable = true)
    private val header = tv("Büşramm", 448, 87, "com.whatsapp:id/conversation_contact_name")

    private fun chat(vararg incoming: String): PhoneAccessibilityService.Snapshot =
        PhoneAccessibilityService.Snapshot(
            "com.whatsapp",
            listOf(header) + incoming.mapIndexed { i, t -> tv(t, 285, 1000 + i * 120) } + input,
            emptyList(),
        )

    /** Positions taken from a real WhatsApp chat read on the test phone (screen width 1220). */
    @Test fun `only left-side message texts count as incoming`() {
        val snap =
            PhoneAccessibilityService.Snapshot(
                "com.whatsapp",
                listOf(
                    header,
                    tv("Naber", 876, 2185),
                    tv("21:45", 1023, 2203, "com.whatsapp:id/date"),
                    tv("İyi senden naber", 285, 2323),
                    tv("21:46", 577, 2344, "com.whatsapp:id/date"),
                ),
                emptyList(),
            )
        assertEquals(listOf("İyi senden naber"), ChatScreenWatch(1220).incoming(snap).filter { it != "Büşramm" })
    }

    @Test fun `a long incoming bubble starting at the left edge is incoming`() {
        val snap =
            PhoneAccessibilityService.Snapshot("com.whatsapp", listOf(tv("çok uzun bir mesaj", 600, 1500, halfWidth = 520)), emptyList())
        assertEquals(listOf("çok uzun bir mesaj"), ChatScreenWatch(1220).incoming(snap))
    }

    @Test fun `the same text arriving again is new`() {
        assertEquals(listOf("tamam"), ChatScreenWatch.fresh(listOf("K", "tamam"), listOf("K", "tamam", "tamam")))
    }

    @Test fun `a scrolled screen reports only the bubble added at the bottom`() {
        assertEquals(listOf("c"), ChatScreenWatch.fresh(listOf("K", "a", "b"), listOf("K", "b", "c")))
        assertEquals(listOf("c"), ChatScreenWatch.fresh(listOf("a", "b"), listOf("b", "c")))
    }

    @Test fun `an unchanged screen has nothing new`() {
        assertEquals(emptyList<String>(), ChatScreenWatch.fresh(listOf("a", "a"), listOf("a", "a")))
    }

    @Test fun `no overlap at all counts every bubble as new`() {
        assertEquals(listOf("x", "y"), ChatScreenWatch.fresh(listOf("a", "b"), listOf("x", "y")))
    }

    @Test fun `the chat is recognised by a name past the first fifteen nodes`() {
        val filler = (1..20).map { UiNode("android.view.View", null, null, null, null, 0, 0, 1, 1) }
        val snap = PhoneAccessibilityService.Snapshot("com.whatsapp", filler + tv("Büşramm", 448, 87) + input, emptyList())
        assertTrue(ChatScreenWatch(1220).inChat(snap, "com.whatsapp", "büşramm"))
    }

    @Test fun `a screen without a message box or of another app is not the chat`() {
        val snap = PhoneAccessibilityService.Snapshot("com.whatsapp", listOf(header, tv("a", 285, 900)), emptyList())
        assertFalse(ChatScreenWatch(1220).inChat(snap, "com.whatsapp", null))
        assertFalse(ChatScreenWatch(1220).inChat(chat("a"), "org.telegram.messenger", null))
    }

    private fun watch(
        screens: List<PhoneAccessibilityService.Snapshot?>,
        idleMs: Long = 120_000,
    ): ChatScreenWatch {
        var clock = 0L
        var i = 0
        return ChatScreenWatch(
            1220,
            snapshot = { screens[minOf(i++, screens.size - 1)] },
            now = { clock },
            pause = {
                clock += it
                yield()
            },
            idleMs = idleMs,
        )
    }

    @Test fun `await wakes on a repeated text`() {
        val r = runBlocking { watch(listOf(chat("tamam"), chat("tamam"), chat("tamam", "tamam"))).await("com.whatsapp", null) }
        assertNotNull(r)
        assertEquals(Effect.CHANGED, r!!.effect)
        assertTrue(r.text.contains("tamam"))
    }

    @Test fun `a quiet open chat returns the leave-the-chat hint`() {
        val r = runBlocking { watch(listOf(chat("a"))).await("com.whatsapp", null) }
        assertNotNull(r)
        assertEquals(Effect.NO_CHANGE, r!!.effect)
        assertTrue(r.text.contains("screen_key"))
    }

    @Test fun `outside the chat or without screen access there is no hint`() {
        val home = PhoneAccessibilityService.Snapshot("com.miui.home", emptyList(), emptyList())
        val r = runBlocking { withTimeoutOrNull(1_000) { watch(listOf(home, null), idleMs = 3_000).await("com.whatsapp", null) } }
        assertNull(r)
    }
}
