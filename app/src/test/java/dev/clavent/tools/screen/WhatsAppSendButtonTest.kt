package dev.clavent.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * WhatsApp's message field is multiline: pressing IME Enter there only adds a newline and
 * never sends. A `screen_type` submit in WhatsApp must click the visible Send button
 * (by view id first, then by a Send/Gönder content description) — and fail without one,
 * never fall back to Enter. [WhatsAppSendButton] is the pure decision behind that;
 * `screen_type` clicks the node at the index of [WhatsAppSendButton.SubmitPlan.TapSend].
 */
class WhatsAppSendButtonTest {
    private fun button(
        desc: String? = null,
        viewId: String? = null,
        text: String? = null,
        enabled: Boolean = true,
    ) = UiNode(
        "android.widget.ImageButton", text, desc, null, viewId, 900, 2000, 1000, 2100,
        clickable = true, enabled = enabled,
    )

    private fun field() =
        UiNode(
            "android.widget.EditText", "selam", null, "Mesaj", "com.whatsapp:id/entry", 0, 1900, 900, 2000,
            editable = true,
        )

    private fun plan(
        pkg: String? = "com.whatsapp",
        searchField: Boolean = false,
        nodes: List<UiNode>,
    ): WhatsAppSendButton.SubmitPlan = WhatsAppSendButton.plan(pkg, searchField, nodes)

    @Test fun `view id match wins over an earlier description match`() {
        val byDesc = button(desc = "Send")
        val byId = button(viewId = "com.whatsapp:id/send")
        assertEquals(
            WhatsAppSendButton.SubmitPlan.TapSend(2),
            plan(nodes = listOf(field(), byDesc, byId)),
        )
    }

    @Test fun `send button is found by Send content description`() {
        assertEquals(
            WhatsAppSendButton.SubmitPlan.TapSend(1),
            plan(nodes = listOf(field(), button(desc = "Send"))),
        )
    }

    @Test fun `send button is found by Gönder content description regardless of case`() {
        assertEquals(
            WhatsAppSendButton.SubmitPlan.TapSend(1),
            plan(nodes = listOf(field(), button(desc = " GÖNDER "))),
        )
    }

    @Test fun `missing send button fails instead of pressing Enter`() {
        // Only the field (and the voice button that replaces Send while it is empty) is on screen.
        val nodes = listOf(field(), button(desc = "Sesli mesaj"))
        assertEquals(WhatsAppSendButton.SubmitPlan.FailNoSendButton, plan(nodes = nodes))
    }

    @Test fun `button text alone is not a send button`() {
        // The choice is by view id or content description, never by a text label.
        assertEquals(
            WhatsAppSendButton.SubmitPlan.FailNoSendButton,
            plan(nodes = listOf(field(), button(text = "Send"))),
        )
    }

    @Test fun `disabled send button is skipped`() {
        val disabled = button(viewId = "com.whatsapp:id/send", enabled = false)
        val byDesc = button(desc = "Gönder")
        assertEquals(
            WhatsAppSendButton.SubmitPlan.TapSend(2),
            plan(nodes = listOf(field(), disabled, byDesc)),
        )
        assertEquals(
            WhatsAppSendButton.SubmitPlan.FailNoSendButton,
            plan(nodes = listOf(field(), disabled)),
        )
    }

    @Test fun `whatsapp business send button is found by its own view id`() {
        val byId = button(viewId = "com.whatsapp.w4b:id/send")
        assertEquals(
            WhatsAppSendButton.SubmitPlan.TapSend(1),
            plan(pkg = "com.whatsapp.w4b", nodes = listOf(field(), byId)),
        )
    }

    @Test fun `whatsapp business send button is found by the Gönder description`() {
        assertEquals(
            WhatsAppSendButton.SubmitPlan.TapSend(1),
            plan(pkg = "com.whatsapp.w4b", nodes = listOf(field(), button(desc = "Gönder"))),
        )
    }

    @Test fun `whatsapp business without a send button fails instead of pressing Enter`() {
        val nodes = listOf(field(), button(desc = "Sesli mesaj"))
        assertEquals(
            WhatsAppSendButton.SubmitPlan.FailNoSendButton,
            plan(pkg = "com.whatsapp.w4b", nodes = nodes),
        )
    }

    @Test fun `search fields and other apps keep the IME Enter submit`() {
        assertEquals(
            WhatsAppSendButton.SubmitPlan.PressEnter,
            plan(searchField = true, nodes = listOf(field())),
        )
        assertEquals(
            WhatsAppSendButton.SubmitPlan.PressEnter,
            plan(pkg = "com.google.android.apps.messaging", nodes = listOf(field())),
        )
        assertEquals(
            WhatsAppSendButton.SubmitPlan.PressEnter,
            plan(pkg = null, nodes = listOf(field())),
        )
    }
}
