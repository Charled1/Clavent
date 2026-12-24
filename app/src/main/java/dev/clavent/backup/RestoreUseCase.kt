package dev.clavent.backup

import java.io.File
import java.io.IOException
import java.nio.file.Files

/** Where restored files land on this device: the three app-private roots a backup mirrors. */
data class BackupTargets(
    val databasesDir: File,
    val sharedPrefsDir: File,
    val filesDir: File,
)

/**
 * Everything a manifest must satisfy before a single byte is written (ADR-0062): known database
 * names only, no schema newer than the installed app, no excluded prefs, and file entries only
 * under the selected roots.
 */
object BackupValidator {
    fun validate(
        manifest: BackupManifest,
        catalog: BackupCatalog,
    ) {
        if (manifest.format !in BackupManifest.SUPPORTED_FORMATS) {
            invalid(BackupFailure.UNSUPPORTED_FORMAT, "unknown backup format")
        }
        manifest.databases.forEach { validateDb(it, catalog) }
        manifest.sharedPrefs.forEach { validatePref(it) }
        manifest.files.forEach { validateFile(it, catalog) }
        manifest.portable?.let { validatePortable(it, manifest) }
    }

    private fun validatePortable(
        portable: BackupManifest.Portable,
        manifest: BackupManifest,
    ) {
        if (portable.entry != BackupArchive.ENTRY_PORTABLE) {
            invalid(BackupFailure.INVALID_ARCHIVE, "bad portable entry")
        }
        if (portable.healthRows < 0 || portable.secretCount < 0) {
            invalid(BackupFailure.INVALID_ARCHIVE, "bad portable sizes")
        }
        if (portable.includesSecrets != (portable.secretCount > 0)) {
            invalid(BackupFailure.INVALID_ARCHIVE, "portable secret flag does not match its count")
        }
        val hasHealthDb = manifest.databases.any { it.name == PortableBackup.HEALTH_DB }
        if (portable.healthRows > 0 && !hasHealthDb) {
            invalid(BackupFailure.INVALID_ARCHIVE, "portable health data without a health database")
        }
    }

    private fun validateDb(
        db: BackupManifest.Db,
        catalog: BackupCatalog,
    ) {
        val current =
            catalog.currentSchemaVersions[db.name]
                ?: invalid(BackupFailure.INVALID_ARCHIVE, "unknown database ${db.name}")
        if (db.entry != "${BackupArchive.DIR_DATABASES}/${db.name}") {
            invalid(BackupFailure.INVALID_ARCHIVE, "bad database entry")
        }
        if (db.schemaVersion < 0 || db.size < 0) invalid(BackupFailure.INVALID_ARCHIVE, "bad database sizes")
        if (db.schemaVersion > current) invalid(BackupFailure.NEWER_SCHEMA, "database schema is newer than the app")
    }

    private fun validatePref(pref: BackupManifest.Pref) {
        if (pref.name.isBlank() || pref.name.contains('/') || SecretNames.isExcludedPrefs(pref.name)) {
            invalid(BackupFailure.INVALID_ARCHIVE, "excluded preferences in backup")
        }
        if (pref.entry != "${BackupArchive.DIR_PREFS}/${pref.name}.xml") {
            invalid(BackupFailure.INVALID_ARCHIVE, "bad preferences entry")
        }
    }

    private fun validateFile(
        file: BackupManifest.FileEntry,
        catalog: BackupCatalog,
    ) {
        val prefix = "${BackupArchive.DIR_FILES}/"
        if (!file.entry.startsWith(prefix) || file.size < 0) invalid(BackupFailure.INVALID_ARCHIVE, "bad file entry")
        val relative = file.entry.removePrefix(prefix)
        val segments = relative.split('/')
        if (segments.any { it.isEmpty() || it == ".." || it == "." }) {
            invalid(BackupFailure.INVALID_ARCHIVE, "unsafe file entry")
        }
        val known = catalog.fileRoots.any { root -> relative == root || relative.startsWith("$root/") }
        if (!known) invalid(BackupFailure.INVALID_ARCHIVE, "file outside the selected roots")
    }

    private fun invalid(
        failure: BackupFailure,
        message: String,
    ): Nothing = throw BackupException(failure, message)
}

/**
 * The atomic swap (ADR-0062): current files are moved aside first, staged files take their
 * place, and any failure moves the originals back. Database `-wal`/`-shm`/`-journal` sidecars
 * are moved aside too, so a stale WAL can never be applied to a restored database.
 */
class RestoreUseCase(
    private val catalog: BackupCatalog,
    private val targets: BackupTargets,
) {
    fun restore(
        extractedDir: File,
        manifest: BackupManifest,
        rollbackDir: File,
    ) {
        BackupValidator.validate(manifest, catalog)
        swap(plan(extractedDir, manifest, rollbackDir), rollbackDir)
    }

    private fun plan(
        extractedDir: File,
        manifest: BackupManifest,
        rollbackDir: File,
    ): List<Step> {
        val steps = mutableListOf<Step>()
        var index = 0

        fun nextAside(): File = File(File(rollbackDir, "step-$index"), "file").also { index++ }
        manifest.databases.forEach { db ->
            val target = File(targets.databasesDir, db.name)
            steps += Step(target, BackupArchive.safeResolve(extractedDir, db.entry), nextAside())
            SIDECAR_SUFFIXES.map { suffix -> File(targets.databasesDir, db.name + suffix) }
                .filter { it.exists() }
                .forEach { sidecar -> steps += Step(sidecar, null, nextAside()) }
        }
        manifest.sharedPrefs.forEach { pref ->
            val target = File(targets.sharedPrefsDir, "${pref.name}.xml")
            steps += Step(target, BackupArchive.safeResolve(extractedDir, pref.entry), nextAside())
        }
        manifest.files.forEach { file ->
            val relative = file.entry.removePrefix("${BackupArchive.DIR_FILES}/")
            val target = BackupArchive.safeResolve(targets.filesDir, relative)
            steps += Step(target, BackupArchive.safeResolve(extractedDir, file.entry), nextAside())
        }
        return steps
    }

    private fun swap(
        steps: List<Step>,
        rollbackDir: File,
    ) {
        val states = mutableListOf<StepState>()
        try {
            steps.forEach { step ->
                val state = StepState(step)
                states += state
                applyStep(state)
            }
            rollbackDir.deleteRecursively()
        } catch (e: IOException) {
            states.asReversed().forEach { rollbackStep(it) }
            throw BackupException(BackupFailure.IO, "restore failed and was rolled back", e)
        }
    }

    private fun applyStep(state: StepState) {
        val step = state.step
        if (step.target.exists()) {
            moveFile(step.target, step.aside)
            state.asideDone = true
        }
        val staged = step.staged ?: return
        step.target.parentFile?.mkdirs()
        moveFile(staged, step.target)
        state.swapped = true
    }

    private fun rollbackStep(state: StepState): Boolean {
        var ok = true
        val target = state.step.target
        if ((state.swapped || state.asideDone) && target.isFile) ok = target.delete() && ok
        if (state.asideDone) ok = moveFileQuietly(state.step.aside, target) && ok
        return ok
    }

    private fun moveFile(
        from: File,
        to: File,
    ) {
        to.parentFile?.mkdirs()
        try {
            Files.move(from.toPath(), to.toPath())
        } catch (e: IOException) {
            copyThenDelete(from, to, e)
        }
    }

    private fun copyThenDelete(
        from: File,
        to: File,
        moveFailure: IOException,
    ) {
        if (!from.isFile) throw moveFailure
        from.copyTo(to, overwrite = false)
        if (!from.delete()) throw BackupException(BackupFailure.IO, "restored file could not be moved into place")
    }

    private fun moveFileQuietly(
        from: File,
        to: File,
    ): Boolean = runCatching { moveFile(from, to) }.isSuccess

    private data class Step(
        val target: File,
        val staged: File?,
        val aside: File,
    )

    private class StepState(
        val step: Step,
    ) {
        var asideDone: Boolean = false
        var swapped: Boolean = false
    }

    private companion object {
        val SIDECAR_SUFFIXES = listOf("-wal", "-shm", "-journal")
    }
}
