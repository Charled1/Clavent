package dev.clavent.backup

import android.database.sqlite.SQLiteDatabase
import dev.clavent.automation.PlainTestApplication
import dev.clavent.diag.DiagLog
import dev.clavent.github.GithubTokens
import dev.clavent.health.FieldCipher
import dev.clavent.settings.ProviderSecrets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Portable backup (ADR-0068): health fields are re-encrypted with the new install's key and
 * secrets move only on explicit opt-in. The two fake ciphers stand in for two Keystore keys:
 * a payload sealed by key A must be unreadable to A after a restore under key B.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = PlainTestApplication::class)
class PortableBackupTest {
    @get:Rule val tmp = TemporaryFolder()

    private val crypto = BackupCrypto(BackupCrypto.MIN_ITERATIONS)
    private val password = "tasinabilir-parola-1".toCharArray()
    private val oldCipher = FakeFieldCipher("eski-cihaz-anahtari")
    private val newCipher = FakeFieldCipher("yeni-cihaz-anahtari")
    private val catalog =
        BackupCatalog(
            currentSchemaVersions = mapOf(HEALTH_DB to HEALTH_SCHEMA),
            fileRoots = listOf("home"),
        )

    private val oldSecrets =
        FakeSecrets(
            mutableMapOf(
                "api_key.test" to SECRET_VALUE,
                ProviderSecrets.PHONE_MCP_TOKEN to MCP_TOKEN_VALUE,
            ),
        )

    @Test fun healthFieldsSurviveTheKeyChange() {
        val into = targets("health-device")
        val bytes = portableArchive(includeSecrets = false)
        val restoredSecrets = FakeSecrets()
        openAndRestore(bytes, into, newCipher, restoredSecrets)
        val restoredDb = File(into.databasesDir, HEALTH_DB)
        HEALTH_ROWS.forEach { (table, id, plain) ->
            val payload = readPayload(restoredDb, table, id)
            assertEquals(plain, newCipher.decrypt(payload))
            assertThrows(Exception::class.java) { oldCipher.decrypt(payload) }
        }
    }

    @Test fun secretsMoveOnlyWhenOptedIn() {
        val included = FakeSecrets()
        openAndRestore(portableArchive(includeSecrets = true), targets("secrets-on"), newCipher, included)
        assertEquals(SECRET_VALUE, included.get("api_key.test"))
        assertEquals(MCP_TOKEN_VALUE, included.get(ProviderSecrets.PHONE_MCP_TOKEN))

        val excluded = FakeSecrets()
        openAndRestore(portableArchive(includeSecrets = false), targets("secrets-off"), newCipher, excluded)
        assertTrue(excluded.names("").isEmpty())
    }

    @Test fun buildLeavesSecretsOutByDefault() {
        val healthDb = createHealthDb(File(tmp.root, "stage/health.db"), oldCipher)
        val off = PortableBackup.build(healthDb, oldCipher, oldSecrets, includeSecrets = false)
        assertTrue(off.secrets.isEmpty())
        assertEquals(HEALTH_ROWS.size, off.health.size)
        val on = PortableBackup.build(healthDb, oldCipher, oldSecrets, includeSecrets = true)
        assertEquals(2, on.secrets.size)
        assertEquals(on, PortableBackup.decode(PortableBackup.encode(on)))
    }

    /** ADR-0129: a sign-in renewed on one phone would end on the other. */
    @Test fun theGithubSignInNeverMoves() {
        val secrets = FakeSecrets(mutableMapOf(GithubTokens.NAME to "gho_s3cr3t", "api_key.test" to SECRET_VALUE))
        assertEquals(listOf("api_key.test"), PortableBackup.exportSecrets(secrets).map { it.name })
    }

    @Test fun wrongPasswordFailsCleanlyAndTouchesNothing() {
        val into = targets("wrong-device")
        File(into.databasesDir, HEALTH_DB).apply {
            parentFile.mkdirs()
            writeText("eski-veri")
        }
        val restoredSecrets = FakeSecrets(mutableMapOf("mevcut" to "deger"))
        val failure =
            assertThrows(BackupException::class.java) {
                openAndRestore(portableArchive(true), into, newCipher, restoredSecrets, "yanlis-parola".toCharArray())
            }
        assertEquals(BackupFailure.WRONG_PASSWORD_OR_CORRUPT, failure.failure)
        assertEquals("eski-veri", File(into.databasesDir, HEALTH_DB).readText())
        assertEquals("deger", restoredSecrets.get("mevcut"))
    }

    @Test fun portableRowWithoutMatchingDatabaseRowIsRefused() {
        val into = targets("tamper-device")
        File(into.databasesDir, HEALTH_DB).apply {
            parentFile.mkdirs()
            writeText("eski-veri")
        }
        val failure =
            assertThrows(BackupException::class.java) {
                openAndRestore(brokenPortableArchive(), into, newCipher, FakeSecrets())
            }
        assertEquals(BackupFailure.INVALID_ARCHIVE, failure.failure)
        assertEquals("eski-veri", File(into.databasesDir, HEALTH_DB).readText())
    }

    @Test fun oldFormatBackupStillRestores() {
        val into = targets("old-device")
        val restoredSecrets = FakeSecrets()
        openAndRestore(oldFormatArchive(), into, newCipher, restoredSecrets)
        assertEquals(HEALTH_SCHEMA, BackupArchive.sqliteUserVersion(File(into.databasesDir, HEALTH_DB)))
        assertTrue(File(into.databasesDir, HEALTH_DB).readBytes().contentEquals(fakeDbBytes()))
        assertTrue(restoredSecrets.names("").isEmpty())
    }

    /** An ORIONBK1 backup from a build whose health.db was schema v1: kept as-is; Room migrates it on open. */
    @Test fun oldFormatBackupWithAnOlderDatabaseSchemaStillRestores() {
        val into = targets("old-schema-device")
        val restoredSecrets = FakeSecrets()
        openAndRestore(oldFormatArchive(schemaVersion = 1), into, newCipher, restoredSecrets)
        assertEquals(1, BackupArchive.sqliteUserVersion(File(into.databasesDir, HEALTH_DB)))
        assertTrue(restoredSecrets.names("").isEmpty())
    }

    @Test fun noSecretReachesTheDiagLog() {
        DiagLog.init(RuntimeEnvironment.getApplication())
        DiagLog.clear()
        openAndRestore(portableArchive(includeSecrets = true), targets("log-device"), newCipher, FakeSecrets())
        val logText = DiagLog.read()
        assertFalse(logText.contains(SECRET_VALUE))
        assertFalse(logText.contains(MCP_TOKEN_VALUE))
        assertFalse(logText.contains(HEALTH_SECRET_NOTE))
    }

    private fun targets(name: String): BackupTargets {
        val root = File(tmp.root, name).apply { mkdirs() }
        return BackupTargets(File(root, "databases"), File(root, "shared_prefs"), File(root, "files"))
    }

    private fun openAndRestore(
        bytes: ByteArray,
        into: BackupTargets,
        cipher: FieldCipher,
        secrets: ProviderSecrets,
        pass: CharArray = password,
    ) {
        val opened =
            BackupOpener.open(
                bytes.inputStream(),
                pass,
                File(tmp.root, "scratch"),
                catalog,
                PortableRestoreStores(healthCipher = cipher, secretStore = secrets),
            )
        opened.use { it.restoreTo(into) }
    }

    private fun portableManifest(
        healthDb: File,
        data: PortableData,
    ) = BackupManifest(
        format = BackupManifest.FORMAT,
        appVersion = "test",
        createdAtEpochMs = CREATED_MS,
        databases = listOf(BackupManifest.Db(HEALTH_DB, HEALTH_SCHEMA, "databases/$HEALTH_DB", healthDb.length())),
        portable =
            BackupManifest.Portable(
                entry = BackupArchive.ENTRY_PORTABLE,
                includesSecrets = data.secrets.isNotEmpty(),
                healthRows = data.health.size,
                secretCount = data.secrets.size,
            ),
    )

    private fun portableArchive(includeSecrets: Boolean): ByteArray {
        val stage = File(tmp.root, "stage-$includeSecrets").apply { mkdirs() }
        val healthDb = createHealthDb(File(stage, "databases/$HEALTH_DB"), oldCipher)
        val data = PortableBackup.build(healthDb, oldCipher, oldSecrets, includeSecrets)
        val portableFile = File(stage, BackupArchive.ENTRY_PORTABLE).apply { writeText(PortableBackup.encode(data)) }
        val zip = File(stage, "backup.zip")
        BackupArchive.writeZip(
            zip,
            portableManifest(healthDb, data),
            listOf(healthDb to "databases/$HEALTH_DB", portableFile to BackupArchive.ENTRY_PORTABLE),
        )
        return ByteArrayOutputStream().also { out -> crypto.encrypt(zip, password, out) }.toByteArray()
    }

    /** The portable section claims a row the database does not have. */
    private fun brokenPortableArchive(): ByteArray {
        val stage = File(tmp.root, "stage-broken").apply { mkdirs() }
        val healthDb = createHealthDb(File(stage, "databases/$HEALTH_DB"), oldCipher)
        val data =
            PortableData(
                health = listOf(HealthField(table = "measurement", id = MISSING_ID, plain = PLAIN_MEASUREMENT)),
            )
        val portableFile = File(stage, BackupArchive.ENTRY_PORTABLE).apply { writeText(PortableBackup.encode(data)) }
        val zip = File(stage, "backup.zip")
        BackupArchive.writeZip(
            zip,
            portableManifest(healthDb, data),
            listOf(healthDb to "databases/$HEALTH_DB", portableFile to BackupArchive.ENTRY_PORTABLE),
        )
        return ByteArrayOutputStream().also { out -> crypto.encrypt(zip, password, out) }.toByteArray()
    }

    /** A format-1 backup in the ORIONBK1 container, exactly as the old app wrote it. */
    private fun oldFormatArchive(schemaVersion: Int = HEALTH_SCHEMA): ByteArray {
        val stage = File(tmp.root, "stage-old-$schemaVersion").apply { mkdirs() }
        val db =
            File(stage, "databases/$HEALTH_DB").apply {
                parentFile.mkdirs()
                writeBytes(fakeDbBytes(schemaVersion))
            }
        val manifest =
            BackupManifest(
                format = FORMAT_V1,
                appVersion = "1.1.0-test",
                createdAtEpochMs = CREATED_MS,
                databases = listOf(BackupManifest.Db(HEALTH_DB, schemaVersion, "databases/$HEALTH_DB", db.length())),
            )
        val zip = File(stage, "backup.zip")
        BackupArchive.writeZip(zip, manifest, listOf(db to "databases/$HEALTH_DB"))
        val oldCrypto = BackupCrypto(BackupCrypto.MIN_ITERATIONS, BackupCrypto.MAGIC_BYTES_V1)
        return ByteArrayOutputStream().also { out -> oldCrypto.encrypt(zip, password, out) }.toByteArray()
    }

    private fun fakeDbBytes(schemaVersion: Int = HEALTH_SCHEMA): ByteArray {
        val bytes = ByteArray(SQLITE_MIN_HEADER)
        "SQLite format 3".toByteArray(Charsets.US_ASCII).copyInto(bytes)
        schemaVersion.toBytesBigEndian().copyInto(bytes, USER_VERSION_OFFSET)
        return bytes + "eski-yedek-govdesi".toByteArray(Charsets.UTF_8)
    }

    private fun createHealthDb(
        file: File,
        cipher: FieldCipher,
    ): File {
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            HEALTH_TABLES.forEach { table ->
                db.execSQL("CREATE TABLE $table (id INTEGER PRIMARY KEY, payload TEXT NOT NULL)")
            }
            HEALTH_ROWS.forEach { (table, id, plain) ->
                db.execSQL("INSERT INTO $table VALUES (?, ?)", arrayOf<Any>(id, cipher.encrypt(plain)))
            }
            db.execSQL("PRAGMA user_version = $HEALTH_SCHEMA")
        }
        return file
    }

    private fun readPayload(
        dbFile: File,
        table: String,
        id: Long,
    ): String =
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT payload FROM $table WHERE id = ?", arrayOf(id.toString())).use { cursor ->
                check(cursor.moveToFirst()) { "row missing after restore" }
                cursor.getString(0)
            }
        }

    private fun Int.toBytesBigEndian(): ByteArray =
        byteArrayOf(
            (this shr BITS_24).toByte(),
            (this shr BITS_16).toByte(),
            (this shr BITS_8).toByte(),
            this.toByte(),
        )

    private class FakeFieldCipher(seed: String) : FieldCipher {
        private val key =
            SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8)), "AES")

        override fun encrypt(plain: String): String {
            val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key) }
            val data = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            val encoder = Base64.getEncoder()
            return encoder.encodeToString(cipher.iv) + ":" + encoder.encodeToString(data)
        }

        override fun decrypt(cipher: String): String {
            val parts = cipher.split(":")
            val decoder = Base64.getDecoder()
            val aes = Cipher.getInstance(TRANSFORM)
            aes.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, decoder.decode(parts[0])))
            return String(aes.doFinal(decoder.decode(parts[1])), Charsets.UTF_8)
        }

        private companion object {
            const val TAG_BITS = 128
            const val TRANSFORM = "AES/GCM/NoPadding"
        }
    }

    private class FakeSecrets(
        val map: MutableMap<String, String> = mutableMapOf(),
    ) : ProviderSecrets {
        override fun get(name: String): String? = map[name]

        override fun put(
            name: String,
            value: String?,
        ) {
            if (value == null) map.remove(name) else map[name] = value
        }

        override fun putSync(
            name: String,
            value: String?,
        ) = put(name, value)

        override fun has(name: String): Boolean = name in map

        override fun names(prefix: String): List<String> = map.keys.filter { it.startsWith(prefix) }.sorted()
    }

    private companion object {
        const val HEALTH_DB = "health.db"
        const val HEALTH_SCHEMA = 2
        const val FORMAT_V1 = 1
        const val CREATED_MS = 1_700_000_000_000L
        const val USER_VERSION_OFFSET = 60
        const val SQLITE_MIN_HEADER = 100
        const val BITS_24 = 24
        const val BITS_16 = 16
        const val BITS_8 = 8
        const val MISSING_ID = 999L
        const val PLAIN_MEASUREMENT = """{"v1":128.0,"v2":82.0,"note":"kahve sonrasi gizli not"}"""
        const val HEALTH_SECRET_NOTE = "kahve sonrasi gizli not"
        const val SECRET_VALUE = "gizli-api-anahtari-degeri"
        const val MCP_TOKEN_VALUE = "gizli-mcp-token-degeri"
        val HEALTH_TABLES = listOf("measurement", "med", "entry", "lab_result", "lab_draft")
        val HEALTH_ROWS =
            listOf(
                Triple("measurement", 7L, PLAIN_MEASUREMENT),
                Triple("med", 3L, """{"name":"ilac-adi","dose":"icim"}"""),
                Triple("entry", 5L, """{"title":"gunluk not"}"""),
                Triple("lab_result", 9L, """{"test":"demir","text":"dusuk"}"""),
                Triple("lab_draft", 11L, """{"source":"foto","rows":[]}"""),
            )
    }
}
