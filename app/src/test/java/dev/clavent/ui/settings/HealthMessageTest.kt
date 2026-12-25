package dev.clavent.ui.settings

import dev.clavent.R
import dev.clavent.settings.HealthIssue
import dev.clavent.setup.SetupLinks
import dev.clavent.setup.ShizukuSetup
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class HealthMessageTest {
    @Test fun `every health issue has its own message`() {
        val ids = HealthIssue.entries.map { healthMessage(it) }
        assertEquals(HealthIssue.entries.size, ids.toSet().size)
        assertEquals(R.string.health_a11y, healthMessage(HealthIssue.ACCESSIBILITY))
    }

    @Test fun `fix goes to the page that can solve it`() {
        assertEquals(HealthFix.Page(SettingsPage.DIAGNOSTICS), healthFix(HealthIssue.ENGINE))
        assertEquals(HealthFix.AccessibilitySettings, healthFix(HealthIssue.ACCESSIBILITY))
        assertEquals(HealthFix.Page(SettingsPage.PHONE_CONTROL), healthFix(HealthIssue.PRIVILEGED))
        assertEquals(HealthFix.NotificationAccess, healthFix(HealthIssue.LISTENER))
        assertEquals(HealthFix.BatteryExemption, healthFix(HealthIssue.BATTERY))
    }

    @Test fun `shizuku message names why it is not ready`() {
        val p = HealthIssue.PRIVILEGED
        assertEquals(R.string.health_shizuku_missing, healthMessage(p, ShizukuSetup.NOT_INSTALLED))
        assertEquals(R.string.health_privileged, healthMessage(p, ShizukuSetup.NOT_RUNNING))
        assertEquals(R.string.health_shizuku_permission, healthMessage(p, ShizukuSetup.NO_PERMISSION))
        assertEquals(R.string.health_shizuku_unsupported, healthMessage(p, ShizukuSetup.UNSUPPORTED))
    }

    @Test fun `shizuku fix does what that state needs`() {
        val p = HealthIssue.PRIVILEGED
        assertEquals(HealthFix.Url(SetupLinks.SHIZUKU_NEXT_RELEASES), healthFix(p, ShizukuSetup.NOT_INSTALLED))
        assertEquals(HealthFix.OpenShizuku, healthFix(p, ShizukuSetup.NOT_RUNNING))
        assertEquals(HealthFix.ShizukuPermission, healthFix(p, ShizukuSetup.NO_PERMISSION))
        assertEquals(HealthFix.Page(SettingsPage.PHONE_CONTROL), healthFix(p, ShizukuSetup.UNSUPPORTED))
    }

    @Test fun `new shizuku strings exist in en and tr`() {
        listOf("values", "values-tr").forEach { dir ->
            val s = File("src/main/res/$dir/strings_settings.xml").readText()
            listOf("health_shizuku_missing", "health_shizuku_permission", "health_shizuku_unsupported").forEach {
                org.junit.Assert.assertTrue("$dir/$it", s.contains("name=\"$it\""))
            }
        }
    }
}
