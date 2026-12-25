package dev.clavent.unlock

import dev.clavent.tools.screen.UiNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinPadPlanTest {
    private fun node(
        text: String? = null,
        desc: String? = null,
        viewId: String? = null,
        editable: Boolean = false,
        password: Boolean = false,
        cls: String = "android.widget.Button",
        clickable: Boolean = true,
    ) = UiNode(cls, text, desc, null, viewId, 0, 0, 10, 10, clickable = clickable, editable = editable, password = password)

    private val pad =
        (0..9).map { node(text = it.toString()) } +
            listOf(node(desc = "Enter", viewId = "com.android.systemui:id/key_enter"), node(text = "Emergency"))

    private val hyperOsField =
        node(viewId = "com.android.systemui:id/pinEntry", editable = true, password = true, cls = "com.android.keyguard.PasswordTextView")

    // HyperOS reports its self-drawn PIN view as editable, but it is no EditText and refuses SET_TEXT.
    @Test fun `a pin pad is tapped even when its pin view claims to be editable`() {
        assertEquals(PinPadAction.Taps(listOf(1, 0, 9, 9), 10), PinPadPlan.plan(pad + hyperOsField, "1099"))
    }

    @Test fun `the pin view alone is not typed into before the keys are there`() {
        assertEquals(PinPadAction.None, PinPadPlan.plan(listOf(hyperOsField), "1234"))
    }

    @Test fun `a password lock without a pad uses its text field`() {
        val field = node(viewId = "com.android.systemui:id/passwordEntry", editable = true, password = true, cls = "android.widget.EditText")
        assertEquals(PinPadAction.SetText(0), PinPadPlan.plan(listOf(field), "abc1"))
        assertEquals(PinPadAction.SetText(0), PinPadPlan.plan(listOf(field), "1234"))
    }

    @Test fun `keys may carry their letters`() {
        val lettered =
            (0..9).map {
                node(
                    desc =
                        if (it == 2) {
                            "2 ABC"
                        } else if (it == 0) {
                            "0 +"
                        } else {
                            it.toString()
                        },
                )
            }
        assertEquals(PinPadAction.Taps(listOf(2, 0), null), PinPadPlan.plan(lettered, "20"))
    }

    @Test fun `a clock or a notification count is not a key`() {
        val noise = listOf(node(text = "5:30", clickable = false), node(text = "5", clickable = false), node(text = "3 bildirim", clickable = false))
        assertEquals(PinPadAction.Taps(listOf(noise.size + 5), noise.size + 10), PinPadPlan.plan(noise + pad, "5"))
    }

    @Test fun `the report names the controls and never their text`() {
        val secret = node(text = "gizli mesaj 4711", desc = "ozel")
        val r = PinPadPlan.report(pad + hyperOsField + secret)
        assertTrue(r, r.contains("digits=10") && r.contains("password_nodes=1") && r.contains("plan=taps"))
        assertTrue(r, r.contains("PasswordTextView") && r.contains("pinEntry"))
        assertFalse(r, r.contains("gizli") || r.contains("4711") || r.contains("ozel"))
    }

    @Test fun `taps digits in order and enter`() {
        assertEquals(PinPadAction.Taps(listOf(1, 0, 9, 9), 10), PinPadPlan.plan(pad, "1099"))
    }

    @Test fun `digits may be described instead of labelled`() {
        val described = (0..9).map { node(desc = it.toString()) }
        assertEquals(PinPadAction.Taps(listOf(4, 2), null), PinPadPlan.plan(described, "42"))
    }

    @Test fun `missing digit gives none`() {
        assertEquals(PinPadAction.None, PinPadPlan.plan(pad.filterNot { it.text == "7" }, "1478"))
    }

    @Test fun `lock screen belongs to system ui or the keyguard package`() {
        assertTrue(PinPadPlan.isKeyguardPackage("com.android.systemui"))
        assertTrue(PinPadPlan.isKeyguardPackage("com.android.keyguard"))
        assertFalse(PinPadPlan.isKeyguardPackage("com.evil.fakelock"))
        assertFalse(PinPadPlan.isKeyguardPackage(null))
    }

    @Test fun `letters need a field`() {
        assertEquals(PinPadAction.None, PinPadPlan.plan(pad, "abc1"))
    }
}
