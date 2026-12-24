package dev.clavent.backup

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.clavent.ClaventApp
import dev.clavent.budget.Entry
import dev.clavent.budget.Kind
import dev.clavent.signal.Wake
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.time.YearMonth

/**
 * The move to a new install, in three runs with the phone's data cleared after the first (scripts/backup-move-check.sh).
 * Without its `phase` argument nothing here runs: it writes into the app it is installed with.
 */
@RunWith(AndroidJUnit4::class)
class BackupMoveInstrumentedTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as ClaventApp
    private val file = File(app.filesDir, "move.bak")

    private fun phase(name: String) = assumeTrue(InstrumentationRegistry.getArguments().getString("phase") == name)

    private fun password() = "a long password".toCharArray()

    @Test fun fill() {
        phase("fill")
        app.ownTools.offerSeeds()
        app.ownTools.store.find("fis-bolen")?.waiting?.let { app.ownTools.store.approve(it.id, it.mark) }
        app.mind.store.update { it.copy(wakes = listOf(Wake(7, night = false, spoke = true, manual = true))) }
        app.secrets.put("move_check", "sealed value")
        app.budgetStore.update(YearMonth.now()) {
            it.copy(entries = it.entries + Entry(LocalDate.now(), 12_345, Kind.VARIABLE, "Yemek", NOTE, ""))
        }
        File(app.filesDir, OLD_CHAT).apply { parentFile?.mkdirs() }.writeText("{\"cwd\":\"/data/user/0/dev.claudephone/files/home\"}\n")
        file.outputStream().use { DeviceBackup.create(app, password(), it, includeSecrets = true) }
    }

    @Test fun restore() {
        phase("restore")
        assertEquals("a new install", 0, entries())
        DeviceBackup.open(app, file.inputStream(), password()).use { it.restoreTo(DeviceBackup.targets(app)) }
    }

    @Test fun look() {
        phase("look")
        assertEquals(1, entries())
        assertNotNull(app.ownTools.store.find("fis-bolen")?.live)
        assertEquals(listOf(7L), app.mind.store.open().wakes.map { it.at })
        assertEquals("sealed value", app.secrets.get("move_check"))
        // Absent when the backup was filled by a build from before the rename.
        File(app.filesDir, OLD_CHAT).takeIf { it.exists() }?.let { assertTrue(it.readText(), it.readText().contains("/${app.packageName}/files/home")) }
    }

    private fun entries() = app.budgetStore.read(YearMonth.now()).entries.count { it.note == NOTE }

    private companion object {
        const val OLD_CHAT = "dsh-log/former.jsonl"
        const val NOTE = "taşınan kayıt"
    }
}
