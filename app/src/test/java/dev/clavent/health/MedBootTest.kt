package dev.clavent.health

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** ADR-0045: a reboot or an update clears the reminder alarm; the reminder receiver sets it again without opening the app. */
class MedBootTest {
    private val manifest = File("src/main/AndroidManifest.xml").readText()

    @Test
    fun `the reminder receiver hears boot and update, stays unexported, and the permission is declared`() {
        assertTrue(manifest.contains("<uses-permission android:name=\"android.permission.RECEIVE_BOOT_COMPLETED\" />"))
        val start = manifest.indexOf("android:name=\".health.MedReminderReceiver\"")
        assertTrue(start >= 0)
        val r = manifest.substring(start, manifest.indexOf("</receiver>", start))
        assertTrue(r, r.contains("android:exported=\"false\""))
        assertTrue(r, r.contains("android.intent.action.BOOT_COMPLETED"))
        assertTrue(r, r.contains("android.intent.action.MY_PACKAGE_REPLACED"))
    }
}
