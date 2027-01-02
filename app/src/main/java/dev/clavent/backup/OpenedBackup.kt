package dev.clavent.backup

import dev.clavent.health.FieldCipher
import dev.clavent.settings.ProviderSecrets
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** The receiving install's own Keystore-backed stores a portable restore writes through (ADR-0068). */
data class PortableRestoreStores(
    val healthCipher: FieldCipher? = null,
    val secretStore: ProviderSecrets? = null,
)

/**
 * A decrypted, validated backup waiting for the user's confirmation (ADR-0062, portable section
 * ADR-0068). The plaintext zip lives only under the caller's scratch directory; [close] deletes it.
 * Without the receiving install's stores in [stores], a backup that carries a portable section is
 * refused before anything is written.
 */
class OpenedBackup internal constructor(
    val manifest: BackupManifest,
    private val zipFile: File,
    private val workDir: File,
    private val catalog: BackupCatalog,
    private val stores: PortableRestoreStores = PortableRestoreStores(),
) : Closeable {
    fun restoreTo(targets: BackupTargets) {
        val extracted = File(workDir, "extracted")
        try {
            checkEntrySet()
            BackupExtractor.extract(zipFile, extracted)
            checkDatabaseVersions(extracted)
            filterExtractedPrefs(extracted)
            FormerPaths.rewrite(extracted, manifest, targets.filesDir)
            val portable = preparePortable(extracted)
            RestoreUseCase(catalog, targets).restore(extracted, manifest, File(workDir, "rollback"))
            Arrival.note(manifest, targets.filesDir)
            applySecrets(portable)
        } catch (e: BackupException) {
            throw e
        } catch (e: IOException) {
            throw BackupException(BackupFailure.IO, "restore failed and was rolled back", e)
        }
    }

    /**
     * Reads and checks the portable section, then re-encrypts its health payloads into the staged
     * database — still below the swap, so a mismatch refuses the restore with nothing written.
     * Secrets are only stored after the swap succeeds. Returns null for a pre-portable backup.
     */
    private fun preparePortable(extracted: File): PortableData? {
        val info = manifest.portable ?: return null
        val staged = BackupArchive.safeResolve(extracted, info.entry)
        val data = PortableBackup.decode(staged.readText())
        if (data.health.size != info.healthRows || data.secrets.size != info.secretCount) {
            invalid("portable section size does not match the manifest")
        }
        if (data.health.isNotEmpty()) applyHealth(extracted, data)
        if (data.secrets.isNotEmpty() && stores.secretStore == null) {
            invalid("portable secrets present but no secret store is available")
        }
        return data
    }

    private fun applyHealth(
        extracted: File,
        data: PortableData,
    ) {
        val cipher = stores.healthCipher ?: invalid("portable health data but no field cipher is available")
        val db =
            manifest.databases.firstOrNull { it.name == PortableBackup.HEALTH_DB }
                ?: invalid("portable health data without a health database")
        PortableBackup.importHealth(BackupArchive.safeResolve(extracted, db.entry), data.health, cipher)
    }

    /** Stores the portable secrets with this install's Keystore key; presence was checked before the swap. */
    private fun applySecrets(data: PortableData?) {
        if (data == null || data.secrets.isEmpty()) return
        val store = stores.secretStore ?: invalid("portable secrets present but no secret store is available")
        PortableBackup.importSecrets(store, data.secrets)
    }

    private fun checkEntrySet() {
        val actual = BackupArchive.entryNames(zipFile).toSet()
        val claimed = manifest.claimedEntries() + BackupArchive.ENTRY_MANIFEST
        if (actual != claimed) invalid("archive entries do not match the manifest")
    }

    private fun checkDatabaseVersions(extracted: File) {
        manifest.databases.forEach { db ->
            val staged = BackupArchive.safeResolve(extracted, db.entry)
            if (BackupArchive.sqliteUserVersion(staged) != db.schemaVersion) {
                invalid("database version does not match the manifest")
            }
        }
    }

    private fun filterExtractedPrefs(extracted: File) {
        manifest.sharedPrefs.forEach { pref ->
            val staged = BackupArchive.safeResolve(extracted, pref.entry)
            val filtered = File(staged.parentFile, staged.name + ".filtered")
            PrefsFilter.filter(staged, filtered)
            Files.move(filtered.toPath(), staged.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun invalid(message: String): Nothing = throw BackupException(BackupFailure.INVALID_ARCHIVE, message)

    override fun close() {
        workDir.deleteRecursively()
    }
}

/** Opens an encrypted backup: decrypts (tag verified), reads the manifest and validates it against the catalog. */
object BackupOpener {
    fun open(
        input: InputStream,
        password: CharArray,
        scratchDir: File,
        catalog: BackupCatalog,
        stores: PortableRestoreStores = PortableRestoreStores(),
    ): OpenedBackup {
        val workDir = File(scratchDir, "backup-" + UUID.randomUUID())
        workDir.mkdirs()
        val zipFile = File(workDir, "backup.zip")
        return try {
            BackupCrypto().decrypt(input, password, zipFile)
            val manifest = BackupArchive.readManifest(zipFile)
            BackupValidator.validate(manifest, catalog)
            OpenedBackup(manifest, zipFile, workDir, catalog, stores)
        } catch (e: BackupException) {
            workDir.deleteRecursively()
            throw e
        } catch (e: IOException) {
            workDir.deleteRecursively()
            throw BackupException(BackupFailure.IO, "backup could not be opened", e)
        }
    }
}
