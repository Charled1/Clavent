package dev.clavent.backup

import android.content.ContentValues
import android.database.SQLException
import android.database.sqlite.SQLiteDatabase
import dev.clavent.github.GithubTokens
import dev.clavent.health.FieldCipher
import dev.clavent.settings.ProviderSecrets
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * One health row's decrypted payload, keyed by table and row id (ADR-0068). The plain text is the
 * row's JSON payload exactly as [FieldCipher] sealed it.
 */
@Serializable
data class HealthField(
    val table: String,
    val id: Long,
    val plain: String,
)

/** One SecretStore entry in plain form (ADR-0068); it only ever exists inside the encrypted container. */
@Serializable
data class SecretEntry(
    val name: String,
    val value: String,
)

/**
 * The portable section of a format-2 backup (ADR-0068): health payloads decrypted from the writing
 * device's Keystore key, plus — only on the user's explicit opt-in — SecretStore entries in plain
 * form. It travels as its own zip entry inside the same PBKDF2/AES-GCM container as every other
 * payload, so its confidentiality is exactly the backup password's strength. Values are never logged.
 */
@Serializable
data class PortableData(
    val health: List<HealthField> = emptyList(),
    val secrets: List<SecretEntry> = emptyList(),
)

/**
 * Builds and applies the portable section. Health export reads the staged `health.db` copy (the same
 * file the zip carries), decrypts every payload column of the known tables and skips rows the current
 * key cannot read — the app skips those rows too. Health import re-encrypts into the staged copy
 * before the atomic swap, so a portable section that does not fit the database refuses the whole
 * restore with nothing written.
 */
object PortableBackup {
    const val HEALTH_DB = "health.db"
    const val MAX_HEALTH_ROWS = 1_000_000
    const val MAX_SECRET_ENTRIES = 10_000

    private val JSON = Json { ignoreUnknownKeys = true }

    /** The portable section for one backup write; secrets stay out unless [includeSecrets] is set. */
    fun build(
        healthDb: File?,
        cipher: FieldCipher,
        secrets: ProviderSecrets,
        includeSecrets: Boolean,
    ): PortableData =
        PortableData(
            health = healthDb?.let { exportHealth(it, cipher) }.orEmpty(),
            secrets = if (includeSecrets) exportSecrets(secrets) else emptyList(),
        )

    fun exportHealth(
        dbFile: File,
        cipher: FieldCipher,
    ): List<HealthField> =
        readPayloads(dbFile).mapNotNull { row ->
            runCatching { cipher.decrypt(row.payload) }.getOrNull()?.let { plain ->
                HealthField(row.table, row.id, plain)
            }
        }

    /** The GitHub sign-in stays behind (ADR-0129): renewed on one phone it would end on the other, and signing in again is one tap. */
    fun exportSecrets(secrets: ProviderSecrets): List<SecretEntry> =
        secrets.names("").filterNot { it == GithubTokens.NAME }.mapNotNull { name ->
            secrets.get(name)?.let { value -> SecretEntry(name, value) }
        }

    fun importHealth(
        dbFile: File,
        fields: List<HealthField>,
        cipher: FieldCipher,
    ) {
        if (fields.isEmpty()) return
        fields.forEach { field -> requireKnownTable(field) }
        try {
            SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                // journal_mode returns a row, so it goes through rawQuery, not execSQL.
                db.rawQuery("PRAGMA journal_mode=DELETE", null).use { cursor -> cursor.moveToFirst() }
                rewritePayloads(db, fields, cipher)
            }
        } catch (e: SQLException) {
            throw BackupException(BackupFailure.INVALID_ARCHIVE, "portable health data does not fit this database", e)
        }
    }

    fun importSecrets(
        secrets: ProviderSecrets,
        entries: List<SecretEntry>,
    ) {
        entries.forEach { entry -> secrets.putSync(entry.name, entry.value) }
    }

    fun encode(data: PortableData): String = JSON.encodeToString(data)

    fun decode(text: String): PortableData {
        val data =
            try {
                JSON.decodeFromString(PortableData.serializer(), text)
            } catch (e: SerializationException) {
                throw BackupException(BackupFailure.INVALID_ARCHIVE, "portable section cannot be read", e)
            }
        requirePortableShape(data)
        data.health.forEach { field -> requireKnownTable(field) }
        return data
    }
}

private fun requirePortableShape(data: PortableData) {
    if (data.health.size > PortableBackup.MAX_HEALTH_ROWS || data.secrets.size > PortableBackup.MAX_SECRET_ENTRIES) {
        throw BackupException(BackupFailure.INVALID_ARCHIVE, "portable section is too large")
    }
    if (data.secrets.any { it.name.isBlank() }) {
        throw BackupException(BackupFailure.INVALID_ARCHIVE, "portable secret entry has no name")
    }
}

private data class EncryptedField(
    val table: String,
    val id: Long,
    val payload: String,
)

private val HEALTH_TABLES = listOf("measurement", "med", "entry", "lab_result", "lab_draft")

private fun requireKnownTable(field: HealthField) {
    if (field.table !in HEALTH_TABLES) {
        throw BackupException(BackupFailure.INVALID_ARCHIVE, "portable health entry names an unknown table")
    }
}

private fun readPayloads(dbFile: File): List<EncryptedField> =
    try {
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            HEALTH_TABLES.flatMap { table -> readTable(db, table) }
        }
    } catch (e: SQLException) {
        throw BackupException(BackupFailure.IO, "health database could not be read for the portable section", e)
    }

private fun readTable(
    db: SQLiteDatabase,
    table: String,
): List<EncryptedField> {
    if (!hasTable(db, table)) return emptyList()
    val rows = mutableListOf<EncryptedField>()
    db.rawQuery("SELECT id, payload FROM $table ORDER BY id", null).use { cursor ->
        while (cursor.moveToNext()) {
            rows += EncryptedField(table, cursor.getLong(0), cursor.getString(1))
        }
    }
    return rows
}

private fun hasTable(
    db: SQLiteDatabase,
    table: String,
): Boolean =
    db.rawQuery(
        "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?",
        arrayOf(table),
    ).use { cursor -> cursor.moveToFirst() }

private fun rewritePayloads(
    db: SQLiteDatabase,
    fields: List<HealthField>,
    cipher: FieldCipher,
) {
    db.beginTransaction()
    try {
        fields.forEach { field -> updateRow(db, field, cipher) }
        db.setTransactionSuccessful()
    } finally {
        db.endTransaction()
    }
}

private fun updateRow(
    db: SQLiteDatabase,
    field: HealthField,
    cipher: FieldCipher,
) {
    val values = ContentValues().apply { put("payload", cipher.encrypt(field.plain)) }
    val updated = db.update(field.table, values, "id = ?", arrayOf(field.id.toString()))
    if (updated != 1) {
        throw BackupException(BackupFailure.INVALID_ARCHIVE, "portable health row is missing from the database")
    }
}
