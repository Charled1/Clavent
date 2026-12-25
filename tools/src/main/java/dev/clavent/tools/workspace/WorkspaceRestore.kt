package dev.clavent.tools.workspace

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * Restores [archive] over [root] safely: the archive is extracted into a fresh staging
 * directory next to [root] first, with every entry path-validated (zip-slip safe, tool-owned
 * dirs and `.git` refused) and entry/total-size caps enforced while streaming. Only after the
 * whole archive extracted successfully are the staged contents moved into [root] (the previous
 * contents are moved aside first, so a failure there can be undone). On any failure the staging
 * (and backup) directories are deleted and [root] is left untouched.
 */
internal fun restoreArchive(
    root: File,
    archive: File,
    maxEntries: Int,
    maxTotalBytes: Long,
) {
    root.mkdirs()
    val parent =
        root.canonicalFile.parentFile
            ?: throw IllegalArgumentException("workspace root has no parent directory")
    val staging = Files.createTempDirectory(parent.toPath(), ".workspace-restore-").toFile()
    val backup = Files.createTempDirectory(parent.toPath(), ".workspace-backup-").toFile()
    try {
        extractToStaging(archive, staging, maxEntries, maxTotalBytes)
        replaceWorkspace(root, staging, backup)
    } finally {
        staging.deleteRecursively()
        backup.deleteRecursively()
    }
}

internal fun extractToStaging(
    archive: File,
    staging: File,
    maxEntries: Int,
    maxTotalBytes: Long,
) {
    ZipFile(archive).use { zip ->
        var entryCount = 0
        var totalBytes = 0L
        for (entry in zip.entries().toList()) {
            entryCount++
            require(entryCount <= maxEntries) {
                "snapshot has too many entries (limit $maxEntries): ${entry.name}"
            }
            totalBytes = extractEntry(zip, staging, entry, totalBytes, maxTotalBytes)
        }
    }
}

private fun extractEntry(
    zip: ZipFile,
    staging: File,
    entry: ZipEntry,
    totalSoFar: Long,
    maxTotalBytes: Long,
): Long {
    val target =
        requireNotNull(WorkspaceGuard.resolveInWorkspace(staging, entry.name)) {
            "unsafe entry in snapshot: ${entry.name}"
        }
    val rel = target.relativeTo(staging.canonicalFile).invariantSeparatorsPath
    require(!WorkspaceGuard.isRefusedSnapshotEntry(rel)) {
        "entry in tool-owned directory refused in snapshot: ${entry.name}"
    }
    if (entry.isDirectory) return totalSoFar
    require(rel.isNotEmpty() && rel != ".") { "unsafe entry in snapshot: ${entry.name}" }
    target.parentFile?.mkdirs()
    return zip.getInputStream(entry).use { input ->
        target.outputStream().buffered().use { out ->
            copyCounting(input, out, totalSoFar, maxTotalBytes)
        }
    }
}

/** Copies [input] to [out], counting uncompressed bytes as they stream past [maxTotalBytes]. */
private fun copyCounting(
    input: InputStream,
    out: OutputStream,
    totalSoFar: Long,
    maxTotalBytes: Long,
): Long {
    var total = totalSoFar
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        total += read
        require(total <= maxTotalBytes) {
            "snapshot uncompressed size exceeds limit ($maxTotalBytes bytes)"
        }
        out.write(buffer, 0, read)
    }
    return total
}

/**
 * Replaces the (non-tool-owned, non-.git) contents of [root] with the staged files in [staging].
 * Current workspace files are moved into [backup] first; if moving the staged files in fails,
 * whatever was placed is removed and the backup is moved back.
 */
private fun replaceWorkspace(
    root: File,
    staging: File,
    backup: File,
) {
    val movedToBackup = mutableListOf<Pair<File, File>>()
    val movedIntoPlace = mutableListOf<File>()
    var failure: Exception? = null
    try {
        for (file in workspaceFiles(root)) {
            val backupTarget = File(backup, file.relativeTo(root).path)
            backupTarget.parentFile?.mkdirs()
            moveFile(file, backupTarget)
            movedToBackup += backupTarget to file
        }
        val staged =
            staging.walkTopDown()
                .filter { it.isFile }
                .sortedBy { it.relativeTo(staging).invariantSeparatorsPath }
                .toList()
        for (file in staged) {
            val target = File(root, file.relativeTo(staging).path)
            target.parentFile?.mkdirs()
            moveFile(file, target)
            movedIntoPlace += target
        }
    } catch (e: IOException) {
        failure = e
    } catch (e: IllegalArgumentException) {
        failure = e
    } catch (e: IllegalStateException) {
        failure = e
    } catch (e: SecurityException) {
        failure = e
    }
    failure?.let {
        rollbackReplace(movedToBackup, movedIntoPlace)
        throw it
    }
}

private fun rollbackReplace(
    movedToBackup: List<Pair<File, File>>,
    movedIntoPlace: List<File>,
) {
    movedIntoPlace.forEach { runCatching { it.delete() } }
    movedToBackup.forEach { (backupFile, original) ->
        runCatching {
            original.parentFile?.mkdirs()
            moveFile(backupFile, original)
        }
    }
}

internal fun moveFile(
    src: File,
    dst: File,
) {
    try {
        Files.move(src.toPath(), dst.toPath())
    } catch (e: IOException) {
        copyThenDelete(src, dst, e)
    }
}

private fun copyThenDelete(
    src: File,
    dst: File,
    moveError: IOException,
) {
    try {
        src.inputStream().use { input -> dst.outputStream().use { input.copyTo(it) } }
        if (!src.delete()) throw IOException("could not move ${src.name} into place")
    } catch (copyError: IOException) {
        runCatching { dst.delete() }
        copyError.addSuppressed(moveError)
        throw copyError
    }
}
