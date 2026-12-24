package dev.clavent.backup

import android.content.Context
import android.database.SQLException
import android.database.sqlite.SQLiteDatabase
import dev.clavent.diag.DiagLog
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** Collects the on-device payload (ADR-0062): consistent database copies, filtered preferences, selected files. */
internal object BackupCollector {
    private const val PREFS_SUFFIX = ".xml"
    private const val ATTACHMENTS_HALF_WRITTEN = "dsh-home/attachments/v1/tmp/"

    fun copyDatabases(
        context: Context,
        dir: File,
    ): List<Pair<Pair<File, String>, BackupManifest.Db>> {
        dir.mkdirs()
        return BackupCatalog.KNOWN_DATABASES.mapNotNull { name ->
            val source = context.getDatabasePath(name)
            if (!source.isFile) return@mapNotNull null
            val staged = File(dir, name)
            copyConsistentDatabase(source, staged)
            val entry = "${BackupArchive.DIR_DATABASES}/$name"
            val db = BackupManifest.Db(name, BackupArchive.sqliteUserVersion(staged), entry, staged.length())
            (staged to entry) to db
        }
    }

    fun copyPrefs(
        context: Context,
        dir: File,
    ): List<Pair<Pair<File, String>, BackupManifest.Pref>> {
        dir.mkdirs()
        val sourceDir = File(context.filesDir.parentFile, "shared_prefs")
        val files =
            sourceDir.listFiles()?.filter { it.isFile && it.name.endsWith(PREFS_SUFFIX) }.orEmpty().sortedBy { it.name }
        return files.mapNotNull { file ->
            val name = file.name.removeSuffix(PREFS_SUFFIX)
            if (SecretNames.isExcludedPrefs(name)) return@mapNotNull null
            context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().commit()
            val staged = File(dir, file.name)
            PrefsFilter.filter(file, staged)
            val entry = "${BackupArchive.DIR_PREFS}/${file.name}"
            (staged to entry) to BackupManifest.Pref(name, entry)
        }
    }

    fun collectSelectedFiles(
        filesDir: File,
        roots: List<String> = BackupCatalog.DEFAULT_FILE_ROOTS,
    ): List<Pair<File, String>> {
        val rootPath = filesDir.canonicalFile.path
        return roots
            .filterNot { it.substringBefore('/') in BackupCatalog.EXCLUDED_FILE_ROOTS }
            .flatMap { relative ->
                val root = File(filesDir, relative)
                if (!root.exists()) emptyList() else selectedBelow(root, filesDir, rootPath)
            }
    }

    private fun selectedBelow(
        root: File,
        filesDir: File,
        rootPath: String,
    ): List<Pair<File, String>> =
        root.walkTopDown()
            .filter { file ->
                val relative = file.relativeTo(filesDir).path.replace(File.separator, "/")
                // The app's own half-written files are gone a moment later, and one that vanishes would end the whole backup.
                val halfWritten = file.extension == "tmp" && !relative.startsWith("home/")
                val excluded = relative.substringBefore('/') in BackupCatalog.EXCLUDED_FILE_ROOTS || relative.startsWith(ATTACHMENTS_HALF_WRITTEN)
                file.isFile && !halfWritten && !Files.isSymbolicLink(file.toPath()) &&
                    file.canonicalFile.path.startsWith(rootPath) && !excluded
            }
            .map { file ->
                val relative = file.relativeTo(filesDir).path.replace(File.separator, "/")
                file to "${BackupArchive.DIR_FILES}/$relative"
            }
            .sortedBy { it.second }
            .toList()

    private fun copyConsistentDatabase(
        source: File,
        staged: File,
    ) {
        try {
            vacuumInto(source, staged)
        } catch (e: SQLException) {
            DiagLog.log("backup", "VACUUM INTO failed (${e.javaClass.simpleName}), checkpoint copy instead")
            checkpointCopy(source, staged)
        } catch (e: IOException) {
            DiagLog.log("backup", "VACUUM INTO failed (${e.javaClass.simpleName}), checkpoint copy instead")
            checkpointCopy(source, staged)
        }
    }

    private fun vacuumInto(
        source: File,
        staged: File,
    ) {
        val escaped = staged.absolutePath.replace("'", "''")
        SQLiteDatabase.openDatabase(source.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("VACUUM INTO '$escaped'")
        }
    }

    private fun checkpointCopy(
        source: File,
        staged: File,
    ) {
        if (staged.exists()) staged.delete()
        SQLiteDatabase.openDatabase(source.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).close()
        }
        source.copyTo(staged, overwrite = false)
    }
}
