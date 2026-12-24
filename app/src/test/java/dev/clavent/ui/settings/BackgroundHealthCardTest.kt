package dev.clavent.ui.settings

import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** P0-07: the card's fallback chains end at a settings page that always exists, in both languages. */
class BackgroundHealthCardTest {
    private val pkg = "dev.clavent"

    @Test fun `battery fix falls back from the exemption dialog to app info`() {
        val specs = batteryExemptionSpecs(pkg)
        assertEquals(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, specs[0].action)
        assertEquals("package:$pkg", specs[0].data)
        assertEquals(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, specs[1].action)
        assertEquals(appDetailsSpec(pkg), specs.last())
    }

    @Test fun `autostart fix tries the HyperOS screen first, then app info`() {
        val specs = autostartSpecs(pkg)
        assertEquals("com.miui.securitycenter", specs.first().componentPackage)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, specs.last().action)
        assertEquals("package:$pkg", specs.last().data)
    }

    @Test fun `every background-health string exists in Turkish and English`() {
        val keys =
            listOf(
                "bg_health_desc",
                "bg_health_battery",
                "bg_health_battery_ok",
                "bg_health_battery_action",
                "bg_health_autostart",
                "bg_health_autostart_ok",
                "bg_health_autostart_off",
                "bg_health_autostart_unknown",
                "bg_health_autostart_open",
                "bg_health_service",
                "bg_health_service_on",
                "bg_health_service_off",
                "bg_health_service_start",
                "bg_health_service_failed",
                "bg_health_service_retry",
                "bg_health_phantom",
                "bg_health_phantom_off",
                "bg_health_phantom_on",
                "bg_health_phantom_unknown",
                "bg_health_phantom_desc",
                "bg_health_last_run",
                "bg_health_last_run_at",
                "bg_health_never",
            )
        for (dir in listOf("values-tr", "values")) {
            val xml = File("src/main/res/$dir/strings_settings.xml").readText()
            keys.forEach { assertTrue("$dir missing $it", xml.contains("name=\"$it\"")) }
        }
    }

    @Test fun `the card reads the keep-alive service and stamps connector runs`() {
        val card = File("src/main/java/dev/clavent/ui/settings/BackgroundHealthCard.kt").readText()
        assertTrue(card.contains("KeepAliveService.live"))
        assertTrue(card.contains("BackgroundRunStore(context).lastConnectorRun()"))
        assertTrue(card.contains("settings_enable_monitor_phantom_procs"))
        val service = File("src/main/java/dev/clavent/keepalive/KeepAliveService.kt").readText()
        assertTrue(service.contains("recordConnectorRun"))
        assertTrue(service.contains("live.value = true"))
        assertTrue(service.contains("live.value = false"))
    }

    @Test fun `the card reads the recorded start failure and offers a retry`() {
        val card = File("src/main/java/dev/clavent/ui/settings/BackgroundHealthCard.kt").readText()
        assertTrue(card.contains("KeepAliveService.startFailed"))
        assertTrue(card.contains("keepAliveStartFailed"))
        assertTrue(card.contains("bg_health_service_failed"))
        assertTrue(card.contains("bg_health_service_retry"))
        val service = File("src/main/java/dev/clavent/keepalive/KeepAliveService.kt").readText()
        assertTrue(service.contains("startFailed.value = true"))
        assertTrue(service.contains("recordForegroundResult"))
    }
}
