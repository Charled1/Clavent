package dev.clavent.backup

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.clavent.ClaventApp
import dev.clavent.signal.MindStore
import dev.clavent.signal.Wake
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File

/** ADR-0068 on a real Android: a backup of the running app, brought back into empty folders. The app itself is not touched. */
@RunWith(AndroidJUnit4::class)
class BackupContentsInstrumentedTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as ClaventApp

    @Test fun whatTheAgentLearnedAndTheUserSetUpComesBack() {
        val before = System.currentTimeMillis()
        app.ownTools.offerSeeds()
        app.mind.store.update { it.copy(wakes = listOf(Wake(before, night = false, spoke = true, manual = true))) }
        val lessons = File(app.filesDir, "dsh-home/android/lessons.json")
        if (!lessons.isFile) lessons.apply { parentFile?.mkdirs() }.writeText("""{"lessons":[]}""")
        val layer = File(app.filesDir, "dsh-home/android/app-layer.patch.yml")
        if (!layer.isFile) layer.writeText("# token")

        val out = ByteArrayOutputStream()
        DeviceBackup.create(app, "a long password".toCharArray(), out)
        val root = File(app.cacheDir, "restored-$before")
        val targets = BackupTargets(File(root, "databases"), File(root, "shared_prefs"), File(root, "files"))
        try {
            DeviceBackup.open(app, out.toByteArray().inputStream(), "a long password".toCharArray()).use { it.restoreTo(targets) }

            for (name in listOf("own-tools/fis-bolen.json", "own-tools/offered.txt", "dsh-home/android/lessons.json")) {
                assertEquals(name, File(app.filesDir, name).readText(), File(targets.filesDir, name).readText())
            }
            assertTrue(File(targets.databasesDir, "budget.db").isFile)
            val files = targets.filesDir.walkTopDown().filter { it.isFile }.map { it.relativeTo(targets.filesDir).path }.toList()
            assertTrue(files.toString(), files.none { it.endsWith(".patch.yml") || it.endsWith(".sealed") || it.startsWith("self-adb") })

            val moved = MindStore(File(targets.filesDir, "proactive"), { "new:$it" }, { it.removePrefix("new:") }).open()
            assertEquals(app.mind.store.open(), moved)
            assertFalse(File(targets.filesDir, "proactive/${MindStore.EXPORT}").exists())
        } finally {
            root.deleteRecursively()
        }
    }
}
