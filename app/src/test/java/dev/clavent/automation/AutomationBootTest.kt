package dev.clavent.automation

import dev.clavent.sourceText
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * B5: reboot and app update clear alarms, so a boot receiver re-arms them without opening the app.
 * RECEIVE_BOOT_COMPLETED was already declared for the medication reminders (ADR-0045); this adds no
 * permission, only a receiver.
 */
class AutomationBootTest {
    private val manifest = File("src/main/AndroidManifest.xml").readText()

    @Test fun `the boot receiver hears boot and update, stays unexported, and reuses the declared permission`() {
        assertTrue(manifest.contains("<uses-permission android:name=\"android.permission.RECEIVE_BOOT_COMPLETED\" />"))
        val start = manifest.indexOf("android:name=\".automation.AutomationBootReceiver\"")
        assertTrue(start >= 0)
        val r = manifest.substring(start, manifest.indexOf("</receiver>", start))
        assertTrue(r, r.contains("android:exported=\"false\""))
        assertTrue(r, r.contains("android.intent.action.BOOT_COMPLETED"))
        assertTrue(r, r.contains("android.intent.action.MY_PACKAGE_REPLACED"))
    }

    @Test fun `the receiver restarts the keepalive service and re-arms the alarms`() {
        val receiver = File("src/main/java/dev/clavent/automation/AutomationBootReceiver.kt").readText()
        assertTrue(receiver.contains("KeepAliveService.start"))
        assertTrue(receiver.contains("resyncAlarms"))
        assertTrue(receiver.contains("startupFailure"))
    }

    @Test fun `the runner re-syncs reminder alarms and the single next-wake alarm`() {
        val runner =
            sourceText("../automation/src/main/java/dev/clavent/automation/TaskRunner.kt")
        assertTrue(runner.contains("fun resyncAlarms"))
        assertTrue(runner.contains("syncReminderAlarms"))
        assertTrue(runner.contains("syncNextWakeAlarm"))
        assertTrue(runner.contains("Schedule.nextWake"))
        // Reminder once tasks keep their own exact alarms; the single next-wake alarm skips them.
        assertTrue(runner.contains("remindOnly"))
        val alarm = File("src/main/java/dev/clavent/automation/AlarmReceiver.kt").readText()
        assertTrue(alarm.contains("EXTRA_SCHEDULED_AT"))
    }
}
