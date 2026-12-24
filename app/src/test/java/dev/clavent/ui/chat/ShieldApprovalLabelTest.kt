package dev.clavent.ui.chat

import dev.clavent.R
import dev.clavent.policy.WorkMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Report 2026-12-16 #1: the composer shield showed only Sor/Otonom while Settings showed Tam onay.
 * Full approval is global (only payment cards ask); the per-chat work mode matters only when it is off.
 */
class ShieldApprovalLabelTest {
    @Test fun `full approval wins over the work mode on the shield`() {
        assertEquals(R.string.full_approval_label, shieldLabelRes(WorkMode.AUTONOMOUS, full = true))
        assertEquals(R.string.full_approval_label, shieldLabelRes(WorkMode.ASK, full = true))
        assertEquals(R.string.work_mode_autonomous, shieldLabelRes(WorkMode.AUTONOMOUS, full = false))
        assertEquals(R.string.work_mode_ask, shieldLabelRes(WorkMode.ASK, full = false))
    }

    @Test fun `the shield reads full approval and explains it with the security page wording`() {
        val composer = File("src/main/java/dev/clavent/ui/chat/ComposerTools.kt").readText()
        assertTrue(composer.contains("fullActive"))
        assertTrue(composer.contains("R.string.security_mode_full_desc"))
        // The menu links to the page that sets it, by the name the page carries.
        assertTrue(composer.contains("stringResource(SettingsPage.SECURITY.title)"))
        assertTrue(composer.contains("openSecurity"))
    }

    @Test fun `the full approval wording says only payments ask, in both languages`() {
        val en = File("src/main/res/values/strings_stitch_settings.xml").readText()
        val tr = File("src/main/res/values-tr/strings_stitch_settings.xml").readText()

        fun line(xml: String) = xml.lines().first { it.contains("name=\"security_mode_full_desc\"") }
        assertTrue(line(en), line(en).contains("payment", ignoreCase = true))
        assertTrue(line(tr), line(tr).contains("ödeme", ignoreCase = true))
        assertTrue(line(en), line(en).contains("only", ignoreCase = true))
        assertTrue(line(tr), line(tr).contains("Yalnızca"))
    }
}
