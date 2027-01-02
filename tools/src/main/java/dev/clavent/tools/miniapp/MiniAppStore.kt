package dev.clavent.tools.miniapp

import dev.clavent.runtime.McpUrls
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/** Quotas of ADR-0061 Karar 7 and the version history depth of Karar 2. */
object MiniAppLimits {
    const val MAX_FILES = 200
    const val MAX_BYTES = 2 * 1024 * 1024
    const val MAX_KV_BYTES = 256 * 1024
    const val MAX_LOG_BYTES = 64 * 1024
    const val KEEP_VERSIONS = 3
}

/** Top-level names inside files/apps/<id>/ that are not part of the installed version's files. */
internal val MINI_APP_RESERVED_TOP = setOf("versions", "kv.json", "log.txt", ".incoming")

/** [path] relative to [root] with '/' separators, for messages and copy destinations. */
internal fun miniAppRelString(
    root: Path,
    path: Path,
): String = root.relativize(path).joinToString("/") { it.toString() }

/** Version directories of [appDir] that still exist, newest first (mtime, then name). */
internal fun miniAppVersionDirs(appDir: File): List<File> {
    val versionsDir = File(appDir, "versions")
    if (!versionsDir.isDirectory) return emptyList()
    return versionsDir
        .listFiles()
        .orEmpty()
        .filter { it.isDirectory && !it.isHidden }
        .sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name })
}

internal fun File.lengthOrZero(): Long = if (isFile) length() else 0L

/** Regular files (count, bytes) under [appDir] outside the reserved top-level names. */
internal fun countAppFiles(appDir: File): Pair<Int, Long> {
    if (!appDir.isDirectory) return 0 to 0L
    var count = 0
    var bytes = 0L
    val rootPath = appDir.toPath()
    Files.walk(rootPath).use { stream ->
        stream.forEach { path ->
            val rel = miniAppRelString(rootPath, path)
            if (Files.isRegularFile(path) && rel.substringBefore('/') !in MINI_APP_RESERVED_TOP) {
                count += 1
                bytes += Files.size(path)
            }
        }
    }
    return count to bytes
}

/**
 * Installed mini apps under files/apps/<id>/ (ADR-0061 Karar 1). Reading lives here; writing is
 * split so each class stays small: [MiniAppInstaller] (install/rollback/delete) and [MiniAppData]
 * (kv + log), both reached through this store. Everything here is reached only through the
 * miniapp_* tools — the directory is a DshApprovals protected path.
 */
class MiniAppStore(
    private val root: File,
    internal val workspaceApps: File,
    hostResolver: McpUrls.HostResolver = McpUrls.SYSTEM_RESOLVER,
) {
    val installer: MiniAppInstaller = MiniAppInstaller(this, workspaceApps, hostResolver)
    val data: MiniAppData = MiniAppData(this)

    data class Entry(
        val id: String,
        val manifest: MiniAppManifest,
    )

    data class Inspection(
        val entry: Entry,
        val versions: List<String>,
        val fileCount: Int,
        val totalBytes: Long,
        val kvBytes: Long,
        val logBytes: Long,
    )

    /** Every installed app plus one error row per folder whose manifest cannot be read. */
    fun listing(): Pair<List<Entry>, List<String>> {
        val dirs =
            root
                .listFiles()
                .orEmpty()
                .filter { it.isDirectory && MiniAppManifests.validId(it.name) }
                .sortedBy { it.name }
        val entries = mutableListOf<Entry>()
        val errors = mutableListOf<String>()
        dirs.forEach { dir ->
            try {
                entries += entryIn(dir)
            } catch (e: MiniAppRejection) {
                errors += "${dir.name}: ${e.message}"
            }
        }
        return entries to errors
    }

    /** The installed app [id], or null when absent; unreadable manifests reject. */
    fun entry(id: String): Entry? {
        checkedId(id)
        val dir = appDirOf(id)
        return if (dir.isDirectory) entryIn(dir) else null
    }

    /** [id] itself when it is a valid mini app id; the gate every name-taking operation passes. */
    internal fun checkedId(id: String): String {
        if (!MiniAppManifests.validId(id)) {
            throw MiniAppRejection("invalid mini app name '$id'")
        }
        return id
    }

    internal fun requireEntry(id: String): Entry = entry(id) ?: throw MiniAppRejection("no mini app named '$id'")

    internal fun appDirOf(id: String): File = File(root, id)

    /** Saved archive versions of [id], newest first. */
    fun versions(id: String): List<String> {
        checkedId(id)
        return miniAppVersionDirs(appDirOf(id)).map { it.name }
    }

    /** Current installed version of [id]; null when absent or unreadable (summaries stay lenient). */
    fun currentVersion(id: String): String? = runCatching { entry(id)?.manifest?.version }.getOrNull()

    fun inspection(id: String): Inspection {
        val found = requireEntry(id)
        val appDir = appDirOf(found.id)
        val (count, bytes) = countAppFiles(appDir)
        return Inspection(
            entry = found,
            versions = versions(found.id),
            fileCount = count,
            totalBytes = bytes,
            kvBytes = File(appDir, "kv.json").lengthOrZero(),
            logBytes = File(appDir, "log.txt").lengthOrZero(),
        )
    }

    private fun entryIn(dir: File): Entry {
        val manifestFile = File(dir, "manifest.json")
        if (!manifestFile.isFile) {
            throw MiniAppRejection("mini app '${dir.name}' has no manifest.json")
        }
        val manifest = MiniAppManifests.parse(manifestFile.readText())
        if (manifest.id != dir.name) {
            throw MiniAppRejection(
                "mini app '${dir.name}' has a manifest for id '${manifest.id}'",
            )
        }
        return Entry(dir.name, manifest)
    }
}
