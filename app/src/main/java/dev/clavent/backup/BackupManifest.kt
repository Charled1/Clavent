package dev.clavent.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * What is inside a backup (ADR-0062, portable section ADR-0068): app version, creation time and, per
 * database, the entry name, byte size and the SQLite schema version the copy was taken at. Format 2
 * adds the optional portable section; format 1 backups carry no [portable] field and restore exactly
 * as before. The manifest is written into the zip before encryption, so it is covered by the GCM tag.
 */
@Serializable
data class BackupManifest(
    val format: Int,
    val appVersion: String,
    val createdAtEpochMs: Long,
    val databases: List<Db> = emptyList(),
    val sharedPrefs: List<Pref> = emptyList(),
    val files: List<FileEntry> = emptyList(),
    val portable: Portable? = null,
    /** The install it was made in; backups from before this field name none. */
    val appId: String? = null,
) {
    @Serializable
    data class Db(
        val name: String,
        val schemaVersion: Int,
        val entry: String,
        val size: Long,
    )

    @Serializable
    data class Pref(
        val name: String,
        val entry: String,
    )

    @Serializable
    data class FileEntry(
        val entry: String,
        val size: Long,
    )

    /** The portable section (ADR-0068): where it lives and how much it carries; values stay inside the zip entry. */
    @Serializable
    data class Portable(
        val entry: String,
        val includesSecrets: Boolean,
        val healthRows: Int,
        val secretCount: Int,
    )

    /** Every payload entry this manifest claims; the zip must contain exactly these plus the manifest itself. */
    fun claimedEntries(): Set<String> =
        databases.map { it.entry }.toSet() + sharedPrefs.map { it.entry }.toSet() + files.map { it.entry }.toSet() +
            listOfNotNull(portable?.entry).toSet()

    companion object {
        const val FORMAT = 2
        const val FORMAT_V1 = 1

        /** Formats this build can restore: current, and the pre-portable layout. */
        val SUPPORTED_FORMATS = setOf(FORMAT_V1, FORMAT)

        private val JSON = Json { ignoreUnknownKeys = true }

        fun encode(manifest: BackupManifest): String = JSON.encodeToString(manifest)

        fun decode(text: String): BackupManifest = JSON.decodeFromString(text)
    }
}
