package dev.clavent.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PasswordFillCheckTest {
    private val ig = "com.instagram.android"
    private val front = ig to "Instagram"
    private val field = FillTarget(isPassword = true, pkg = ig, inWebView = false)
    private val unmarked = FillTarget(isPassword = false, pkg = ig, inWebView = false, editable = true, viewId = "$ig:id/pin", name = "PIN")

    private fun decide(
        fg: Pair<String?, String?> = front,
        saved: Boolean = true,
        exempt: Set<String> = emptySet(),
        target: FillTarget? = field,
        remembered: Boolean = false,
    ) = PasswordFillCheck.decide(fg, saved, exempt, target, remembered)

    private fun refusal(d: FillDecision) = (d as FillDecision.Refuse).reason

    @Test fun `fills when every check passes`() {
        assertEquals(FillDecision.Fill, decide())
    }

    @Test fun `no app in front is refused`() {
        assertTrue(refusal(decide(fg = null to null)).contains("no app", ignoreCase = true))
    }

    @Test fun `vault blocked apps are refused even with a saved password`() {
        assertTrue(refusal(decide(fg = "com.garanti.cepsubesi" to "Garanti", target = field.copy(pkg = "com.garanti.cepsubesi"))).contains("not allowed"))
        assertTrue(refusal(decide(fg = "com.android.chrome" to "Chrome", target = field.copy(pkg = "com.android.chrome"))).contains("not allowed"))
    }

    @Test fun `exempted finance app may be filled`() {
        val w = "com.droid4you.application.wallet"
        assertEquals(FillDecision.Fill, decide(fg = w to "Wallet", exempt = setOf(w), target = field.copy(pkg = w)))
    }

    @Test fun `missing saved password points to settings`() {
        assertTrue(refusal(decide(saved = false)).contains("App passwords"))
    }

    @Test fun `no field is refused`() {
        assertTrue(refusal(decide(target = null)).contains("no", ignoreCase = true))
    }

    @Test fun `field of another app is refused`() {
        assertTrue(refusal(decide(target = field.copy(pkg = "com.evil.overlay"))).contains("another app"))
        assertTrue(refusal(decide(target = field.copy(pkg = null))).contains("another app"))
        assertTrue(refusal(decide(target = unmarked.copy(pkg = "com.evil.overlay"))).contains("another app"))
    }

    @Test fun `web page field is refused`() {
        assertTrue(refusal(decide(target = field.copy(inWebView = true))).contains("web page"))
        assertTrue(refusal(decide(target = unmarked.copy(inWebView = true))).contains("web page"))
    }

    @Test fun `an unmarked text field asks the user first`() {
        assertEquals(FillDecision.AskUser("PIN"), decide(target = unmarked))
    }

    @Test fun `an unmarked field the user allowed before is filled without asking`() {
        assertEquals(FillDecision.Fill, decide(target = unmarked, remembered = true))
    }

    @Test fun `a field without an id is never remembered`() {
        assertEquals(FillDecision.AskUser("PIN"), decide(target = unmarked.copy(viewId = null), remembered = true))
    }

    @Test fun `something that is not a text field is refused`() {
        assertTrue(refusal(decide(target = unmarked.copy(editable = false))).contains("not a text field"))
    }

    @Test fun `remembered fields are stored per app and field id`() {
        assertEquals("app_pw_field:$ig|$ig:id/pin", vaultFieldKey(ig, "$ig:id/pin"))
        assertEquals(ig, vaultFieldPackage("app_pw_field:$ig|$ig:id/pin"))
        // Separate from the passwords themselves (VAULT_PREFIX listing must not see them).
        assertTrue(!vaultFieldKey(ig, "x").startsWith(VAULT_PREFIX))
    }

    @Test fun `only the user answers the unmarked field question`() {
        val src = File("../tools/src/main/java/dev/clavent/tools/screen/PasswordFill.kt").readText()
        assertTrue(src.contains("TaskCalls.UserOnly()"))
    }
}
