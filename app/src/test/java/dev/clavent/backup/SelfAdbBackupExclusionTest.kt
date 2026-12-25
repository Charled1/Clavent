package dev.clavent.backup

import dev.clavent.selfadb.SelfAdbLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** ADR-0063: the wrapped self-ADB key (filesDir/self-adb) must never be collected into a backup. */
class SelfAdbBackupExclusionTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `the self-adb root is excluded and not a default file root`() {
        assertTrue("self-adb" in BackupCatalog.EXCLUDED_FILE_ROOTS)
        assertTrue(BackupCatalog.DEFAULT_FILE_ROOTS.none { it.startsWith("self-adb") })
        assertEquals("self-adb", SelfAdbLink.KEY_DIR_NAME)
    }

    @Test fun `collector skips the self-adb key file while taking normal files`() {
        val filesDir = File(tmp.root, "files").apply { mkdirs() }
        File(filesDir, "home").mkdirs()
        File(filesDir, "home/notes.txt").writeText("keep me")
        val keyDir = File(filesDir, "self-adb").apply { mkdirs() }
        File(keyDir, "adb-key.bin").writeBytes(byteArrayOf(1, 2, 3))
        File(keyDir, "paired").writeText("paired")

        val entries = BackupCollector.collectSelectedFiles(filesDir).map { it.second }

        assertEquals(listOf("files/home/notes.txt"), entries)
    }

    @Test fun `the walk-level filter excludes self-adb below a selected parent root`() {
        // Selecting the files root itself (".") as the parent: the root-level filter cannot reject
        // self-adb there, so only the per-file walk filter keeps the key out of the backup.
        val filesDir = File(tmp.root, "files").apply { mkdirs() }
        File(filesDir, "home").mkdirs()
        File(filesDir, "home/notes.txt").writeText("keep me")
        val keyDir = File(filesDir, "self-adb").apply { mkdirs() }
        File(keyDir, "adb-key.bin").writeBytes(byteArrayOf(1, 2, 3))
        File(keyDir, "paired").writeText("paired")

        val entries = BackupCollector.collectSelectedFiles(filesDir, roots = listOf(".")).map { it.second }

        assertEquals(listOf("files/home/notes.txt"), entries)
    }
}
