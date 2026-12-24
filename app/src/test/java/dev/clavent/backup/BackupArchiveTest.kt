package dev.clavent.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Create → open → restore against a fake device tree (no Android APIs). */
class BackupArchiveTest {
    @get:Rule val tmp = TemporaryFolder()

    private val crypto = BackupCrypto(BackupCrypto.MIN_ITERATIONS)
    private val password = "yedek-parola-1".toCharArray()
    private val catalog =
        BackupCatalog(
            currentSchemaVersions = mapOf(DB_NAME to SCHEMA_CURRENT),
            fileRoots = listOf("home", "projects.json"),
        )

    private fun fakeDbFile(
        dir: File,
        version: Int,
        payload: String,
    ): File {
        val bytes = ByteArray(SQLITE_MIN_HEADER)
        "SQLite format 3".toByteArray(Charsets.US_ASCII).copyInto(bytes)
        version.toBytesBigEndian().copyInto(bytes, USER_VERSION_OFFSET)
        val file = File(dir, DB_NAME).apply { parentFile.mkdirs() }
        file.writeBytes(bytes + payload.toByteArray(Charsets.UTF_8))
        return file
    }

    private fun stagedSource(schema: Int): File {
        val stage = File(tmp.root, "stage-$schema").apply { mkdirs() }
        val db = fakeDbFile(File(stage, "databases"), schema, DB_PAYLOAD)
        val prefs =
            File(stage, "shared_prefs/settings.xml").apply {
                parentFile.mkdirs()
                writeText(PREFS_WITH_SECRET)
            }
        val filtered = File(stage, "shared_prefs/settings-filtered.xml")
        PrefsFilter.filter(prefs, filtered)
        val note =
            File(stage, "files/home/not.txt").apply {
                parentFile.mkdirs()
                writeText(NOTE_TEXT)
            }
        val manifest =
            BackupManifest(
                format = BackupManifest.FORMAT,
                appVersion = "1.1.0-test",
                createdAtEpochMs = CREATED_MS,
                databases =
                    listOf(
                        BackupManifest.Db(DB_NAME, schema, "databases/$DB_NAME", db.length()),
                    ),
                sharedPrefs = listOf(BackupManifest.Pref("settings", "shared_prefs/settings.xml")),
                files = listOf(BackupManifest.FileEntry("files/home/not.txt", note.length())),
            )
        val zip = File(stage, "backup.zip")
        BackupArchive.writeZip(
            zip,
            manifest,
            listOf(
                db to "databases/$DB_NAME",
                filtered to "shared_prefs/settings.xml",
                note to "files/home/not.txt",
            ),
        )
        return zip
    }

    private fun encryptedArchive(schema: Int = SCHEMA_CURRENT): ByteArray =
        ByteArrayOutputStream().also { out -> crypto.encrypt(stagedSource(schema), password, out) }.toByteArray()

    private fun targets(name: String): BackupTargets {
        val root = File(tmp.root, name).apply { mkdirs() }
        return BackupTargets(File(root, "databases"), File(root, "shared_prefs"), File(root, "files"))
    }

    private fun openAndRestore(
        bytes: ByteArray,
        into: BackupTargets,
        pass: CharArray = password,
    ) {
        val opened = BackupOpener.open(bytes.inputStream(), pass, File(tmp.root, "scratch"), catalog)
        opened.use { it.restoreTo(into) }
    }

    @Test fun sqliteUserVersionIsReadFromHeader() {
        val db = fakeDbFile(tmp.root, SCHEMA_CURRENT, "x")
        assertEquals(SCHEMA_CURRENT, BackupArchive.sqliteUserVersion(db))
    }

    @Test fun roundTripRestoresDbPrefsAndFiles() {
        val into = targets("device")
        openAndRestore(encryptedArchive(), into)
        assertEquals(SCHEMA_CURRENT, BackupArchive.sqliteUserVersion(File(into.databasesDir, DB_NAME)))
        assertEquals(NOTE_TEXT, File(into.filesDir, "home/not.txt").readText())
        val prefs = File(into.sharedPrefsDir, "settings.xml").readText()
        assertTrue(prefs.contains("DARK"))
        assertFalse(prefs.contains(SECRET_VALUE))
    }

    @Test fun secretsNeverReachTheArchive() {
        val zip = stagedSource(SCHEMA_CURRENT)
        val bytes = ByteArrayOutputStream().also { out -> crypto.encrypt(zip, password, out) }.toByteArray()
        val plain = File(tmp.root, "plain.zip")
        crypto.decrypt(bytes.inputStream(), password, plain)
        val prefsText =
            ZipFile(plain).use { z ->
                val entry = z.getEntry("shared_prefs/settings.xml")
                z.getInputStream(entry).readBytes().toString(Charsets.UTF_8)
            }
        assertFalse(prefsText.contains(SECRET_VALUE))
        assertFalse(prefsText.contains("api_key"))
        assertTrue(prefsText.contains("DARK"))
    }

    @Test fun wrongPasswordWritesNothing() {
        val into = targets("device-wrong")
        File(into.databasesDir, DB_NAME).apply {
            parentFile.mkdirs()
            writeText("eski-veri")
        }
        assertThrows(BackupException::class.java) {
            openAndRestore(encryptedArchive(), into, "yanlis-parola-1".toCharArray())
        }
        assertEquals("eski-veri", File(into.databasesDir, DB_NAME).readText())
    }

    @Test fun tamperedArchiveWritesNothing() {
        val into = targets("device-tamper")
        File(into.databasesDir, DB_NAME).apply {
            parentFile.mkdirs()
            writeText("eski-veri")
        }
        val tampered = encryptedArchive()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex] + 1).toByte()
        assertThrows(BackupException::class.java) { openAndRestore(tampered, into) }
        assertEquals("eski-veri", File(into.databasesDir, DB_NAME).readText())
    }

    @Test fun newerSchemaIsRefused() {
        val into = targets("device-newer")
        val failure =
            assertThrows(BackupException::class.java) { openAndRestore(encryptedArchive(SCHEMA_NEWER), into) }
        assertEquals(BackupFailure.NEWER_SCHEMA, failure.failure)
        assertFalse(File(into.databasesDir, DB_NAME).exists())
    }

    @Test fun olderSchemaRestoresAndWouldMigrateOnOpen() {
        val into = targets("device-older")
        openAndRestore(encryptedArchive(SCHEMA_OLDER), into)
        assertEquals(SCHEMA_OLDER, BackupArchive.sqliteUserVersion(File(into.databasesDir, DB_NAME)))
    }

    @Test fun zipPathEscapeIsRefused() {
        val evil = File(tmp.root, "evil-stage").apply { mkdirs() }
        val manifest =
            BackupManifest(
                format = BackupManifest.FORMAT,
                appVersion = "1.1.0-test",
                createdAtEpochMs = CREATED_MS,
                databases = emptyList(),
                sharedPrefs = emptyList(),
                files = listOf(BackupManifest.FileEntry("../evil.txt", 1)),
            )
        val zip = File(evil, "evil.zip")
        zip.outputStream().buffered().use { stream ->
            ZipOutputStream(stream).use { out ->
                out.putNextEntry(ZipEntry("manifest.json"))
                out.write(BackupManifest.encode(manifest).toByteArray(Charsets.UTF_8))
                out.closeEntry()
                out.putNextEntry(ZipEntry("../evil.txt"))
                out.write(1)
                out.closeEntry()
            }
        }
        val bytes = ByteArrayOutputStream().also { out -> crypto.encrypt(zip, password, out) }.toByteArray()
        assertThrows(BackupException::class.java) { openAndRestore(bytes, targets("device-evil")) }
        assertFalse("escaped file must not be created", File(tmp.root, "evil.txt").exists())
    }

    @Test fun failedSwapRollsBackEarlierFiles() {
        val into = targets("device-rollback")
        val existingDb = File(into.databasesDir, DB_NAME)
        existingDb.parentFile.mkdirs()
        existingDb.writeText("eski-db")
        val stageDir = File(tmp.root, "rollback-stage").apply { mkdirs() }
        val stagedDb = fakeDbFile(File(stageDir, "databases"), SCHEMA_CURRENT, "yeni")
        val missing = File(stageDir, "files/home/not.txt")
        val manifest =
            BackupManifest(
                format = BackupManifest.FORMAT,
                appVersion = "1.1.0-test",
                createdAtEpochMs = CREATED_MS,
                databases = listOf(BackupManifest.Db(DB_NAME, SCHEMA_CURRENT, "databases/$DB_NAME", stagedDb.length())),
                sharedPrefs = emptyList(),
                files = listOf(BackupManifest.FileEntry("files/home/not.txt", 1)),
            )
        val useCase = RestoreUseCase(catalog, into)
        assertThrows(BackupException::class.java) {
            useCase.restore(stageDir, manifest, File(tmp.root, "rollback"))
        }
        assertEquals("eski-db", existingDb.readText())
        assertFalse(missing.exists())
    }

    @Test fun restoredDbBytesMatchTheBackedUpOnes() {
        val into = targets("device-bytes")
        openAndRestore(encryptedArchive(), into)
        val source = fakeDbFile(File(tmp.root, "known"), SCHEMA_CURRENT, DB_PAYLOAD)
        assertArrayEquals(source.readBytes(), File(into.databasesDir, DB_NAME).readBytes())
    }

    private fun Int.toBytesBigEndian(): ByteArray =
        byteArrayOf(
            (this shr BITS_24).toByte(),
            (this shr BITS_16).toByte(),
            (this shr BITS_8).toByte(),
            this.toByte(),
        )

    private companion object {
        const val DB_NAME = "budget.db"
        const val SCHEMA_CURRENT = 5
        const val SCHEMA_NEWER = SCHEMA_CURRENT + 1
        const val SCHEMA_OLDER = SCHEMA_CURRENT - 1
        const val CREATED_MS = 1_700_000_000_000L
        const val USER_VERSION_OFFSET = 60
        const val SQLITE_MIN_HEADER = 100
        const val BITS_24 = 24
        const val BITS_16 = 16
        const val BITS_8 = 8
        const val DB_PAYLOAD = "tablo-verisi"
        const val NOTE_TEXT = "merhaba yedek"
        const val SECRET_VALUE = "gizli-anahtar-degeri"
        const val PREFS_WITH_SECRET =
            "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>" +
                "<map><string name=\"theme\">DARK</string>" +
                "<string name=\"api_key\">$SECRET_VALUE</string></map>"
    }
}
