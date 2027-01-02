package dev.clavent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What works while Clavent is closed stays there, and a mini app never does. */
class ClosedAppTest {
    private val manifest = File("src/main/AndroidManifest.xml").readText()

    @Test fun `the bubble, widgets, tiles, assistant key and wake word are declared`() {
        assertTrue("quick settings", Regex("android.service.quicksettings.action.QS_TILE").findAll(manifest).count() >= 2)
        assertTrue("home screen widgets", Regex("android.appwidget.action.APPWIDGET_UPDATE").findAll(manifest).count() >= 2)
        assertTrue("assistant key", "android.service.voice.VoiceInteractionService" in manifest)
        assertTrue("floating bubble", "android.permission.SYSTEM_ALERT_WINDOW" in manifest)
        assertTrue("wake word", "android.permission.FOREGROUND_SERVICE_MICROPHONE" in manifest)
    }

    @Test fun `selected text can be asked about and saved from any app`() {
        listOf(".quick.QuickChatActivity", ".capture.SaveSelectionActivity").forEach {
            assertTrue(it, "android.intent.action.PROCESS_TEXT" in manifest.substringAfter(it).substringBefore("</activity"))
        }
    }

    @Test fun `no mini app code can wake itself`() {
        val code =
            listOf("src/main/java/dev/clavent/ui/home", "../tools/src/main/java/dev/clavent/tools/miniapp").flatMap {
                File(it).listFiles().orEmpty().filter {
                        f ->
                    f.name.startsWith("MiniApp")
                }
            }
        assertTrue(code.size > 8)
        code.forEach { f ->
            val text = f.readText()
            listOf("AlarmManager", "WorkManager", "JobScheduler", "startForegroundService").forEach { assertFalse("${f.name}: $it", it in text) }
        }
    }
}
