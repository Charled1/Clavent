package dev.clavent.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Backup page (Stitch 05): the "what's inside" cards are derived from the real catalog (no invented
 * counts), every safety path of the old page stays wired (password rules, secrets opt-in, SAF write
 * with its byte count, restore preview), and the mockup's history/location claims stay absent.
 */
class BackupStitchTest {
    @Test fun `every database and file root of the real catalog is named, and nothing else`() {
        val held = BackupPart.entries.flatMap { it.holds }
        assertEquals((BackupCatalog.KNOWN_DATABASES + BackupCatalog.DEFAULT_FILE_ROOTS).toSet(), held.toSet())
        assertEquals(held.size, held.toSet().size)
        assertEquals(BackupPart.entries.toList(), backupParts())
    }

    @Test fun `a part the catalog does not collect is not named`() {
        val catalog = BackupCatalog(BackupCatalog.SCHEMA_VERSIONS, BackupPart.RECORDS.holds + BackupPart.CHATS.holds)
        assertEquals(listOf(BackupPart.RECORDS, BackupPart.CHATS), backupParts(catalog))
    }

    private val screen = File("src/main/java/dev/clavent/backup/BackupScreen.kt").readText()
    private val stitch = File("src/main/java/dev/clavent/backup/BackupStitch.kt").readText()
    private val flow = File("src/main/java/dev/clavent/backup/BackupFlow.kt").readText()

    @Test fun `password rules and the secrets opt-in stay wired`() {
        assertTrue(screen.contains("MIN_PASSWORD_LENGTH"))
        assertTrue(screen.contains("password.length < MIN_PASSWORD_LENGTH"))
        assertTrue(screen.contains("password != repeated"))
        assertTrue(screen.contains("writeBackup(context, uri, password, includeSecrets)"))
        assertTrue(stitch.contains("R.string.backup_include_secrets_warn"))
        assertTrue(stitch.contains("R.string.bak_adb_detail"))
        assertTrue(flow.contains("CountingOutputStream"))
    }

    @Test fun `restore still asks through the picker, password and preview`() {
        assertTrue(screen.contains("ActivityResultContracts.OpenDocument()"))
        assertTrue(screen.contains("ActivityResultContracts.CreateDocument"))
        assertTrue(screen.contains("R.string.backup_restore_warn"))
        assertTrue(screen.contains("restorePreviewDialog"))
        assertTrue(screen.contains("onConfirm = { restoreOpened(context, scope, state, backup) }"))
    }

    @Test fun `no invented last-backup or history state is shown`() {
        val all = screen + stitch
        assertFalse(all.contains("backup_last"))
        assertFalse(all.contains("backup_history"))
        assertFalse(all.contains("backup_location"))
    }

    @Test fun `new backup strings exist in both languages`() {
        val keys =
            listOf(
                "backup_subtitle",
                "backup_create_now",
                "backup_pick_file",
                "backup_section_contents",
                "backup_section_excluded",
                "backup_contents_settings",
                "backup_contents_settings_detail",
            )
        for (dir in listOf("values", "values-tr")) {
            val xml = File("src/main/res/$dir/strings_backup.xml").readText()
            keys.forEach { assertTrue("$dir/$it", xml.contains("name=\"$it\"")) }
        }
    }
}
