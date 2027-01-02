package dev.clavent.tools.miniapp

import dev.clavent.mcp.PhoneTool
import dev.clavent.runtime.McpUrls
import dev.clavent.tools.workspace.WorkspaceGuard
import java.io.File
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

private const val INCOMING_DIR = ".incoming"

/** One source file found by [scanSource]: path relative to the source root, and its size. */
private data class ScannedFile(
    val relativePath: String,
    val size: Long,
)

private class SourceScan(val files: List<ScannedFile>) {
    val totalBytes: Long get() = files.sumOf { it.size }
}

/**
 * [source] resolved under the workspace apps folder. Blank, escaping ("..", absolute outside,
 * symlink out) and missing sources reject; the canonical-path check is [WorkspaceGuard]'s.
 */
private fun resolveSourceDir(
    workspaceApps: File,
    source: String,
): File {
    val resolved = runCatching { WorkspaceGuard.resolveInWorkspace(workspaceApps, source) }.getOrNull()
    if (resolved == null || resolved == workspaceApps.canonicalFile) {
        throw MiniAppRejection("source '$source' must be a folder inside the workspace apps folder")
    }
    if (!resolved.isDirectory) {
        throw MiniAppRejection("source folder '$source' does not exist in the workspace apps folder")
    }
    return resolved
}

/**
 * Every regular file under [dir] with quotas enforced while walking, so an oversized source is
 * refused before anything is copied. Symlinks anywhere in the tree reject (zip-slip style escape).
 */
private fun scanSource(dir: File): SourceScan {
    val rootPath = dir.toPath()
    val rootReal = rootPath.toRealPath()
    val rootCanon = dir.canonicalFile
    val files = mutableListOf<ScannedFile>()
    var total = 0L
    Files.walkFileTree(
        rootPath,
        object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(
                path: Path,
                attrs: BasicFileAttributes,
            ): FileVisitResult {
                if (path != rootPath && Files.isSymbolicLink(path)) {
                    throw MiniAppRejection(
                        "symbolic link in the mini app source: ${miniAppRelString(rootPath, path)}",
                    )
                }
                if (path != rootPath) {
                    val real = runCatching { path.toRealPath() }.getOrNull()
                    if (real == null || !real.startsWith(rootReal)) {
                        throw MiniAppRejection(
                            "source folder escapes the source folder: ${miniAppRelString(rootPath, path)}",
                        )
                    }
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(
                path: Path,
                attrs: BasicFileAttributes,
            ): FileVisitResult {
                val rel = miniAppRelString(rootPath, path)
                if (Files.isSymbolicLink(path)) {
                    throw MiniAppRejection("symbolic link in the mini app source: $rel")
                }
                val canonical = runCatching { path.toFile().canonicalFile }.getOrNull()
                if (canonical == null || !canonical.path.startsWith(rootCanon.path + File.separator)) {
                    throw MiniAppRejection("source file escapes the source folder: $rel")
                }
                if (!attrs.isRegularFile) return FileVisitResult.CONTINUE
                total += attrs.size()
                if (total > MiniAppLimits.MAX_BYTES) {
                    throw MiniAppRejection(
                        "mini app source exceeds the ${MiniAppLimits.MAX_BYTES}-byte (2 MB) quota",
                    )
                }
                files += ScannedFile(rel, attrs.size())
                if (files.size > MiniAppLimits.MAX_FILES) {
                    throw MiniAppRejection(
                        "mini app source has more than ${MiniAppLimits.MAX_FILES} files",
                    )
                }
                return FileVisitResult.CONTINUE
            }
        },
    )
    return SourceScan(files)
}

/**
 * Copies [sourceDir] into [destDir], skipping the reserved top-level names of the installed layout.
 * The source sits in the agent's workspace and may change between the scan and this copy, so links
 * are never followed here and the copied tree (in the protected apps folder, out of the agent's
 * reach) is scanned again: a link or quota breach that appeared after the first scan rejects.
 */
private fun copyAppTree(
    sourceDir: File,
    destDir: File,
) {
    val rootPath = sourceDir.toPath()
    Files.walk(rootPath).use { stream -> stream.forEach { copyAppPath(it, rootPath, destDir) } }
    scanSource(destDir)
}

private fun copyAppPath(
    path: Path,
    rootPath: Path,
    destDir: File,
) {
    val rel = miniAppRelString(rootPath, path)
    if (rel.substringBefore('/') in MINI_APP_RESERVED_TOP) return
    val dest = if (rel.isEmpty()) destDir else File(destDir, rel)
    if (path != rootPath && Files.isSymbolicLink(path)) {
        throw MiniAppRejection("symbolic link in the mini app source: $rel")
    }
    if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
        dest.mkdirs()
    } else {
        dest.parentFile?.mkdirs()
        Files.copy(path, dest.toPath(), LinkOption.NOFOLLOW_LINKS)
    }
}

/** The normalized manifest of a scanned source; a missing page or manifest.json and an app.mini that does not open reject here. */
private fun manifestIn(
    sourceDir: File,
    source: String,
    scan: SourceScan,
): MiniAppManifest {
    val pages = scan.files.count { it.relativePath == "index.html" || it.relativePath == MINI_SOURCE }
    if (pages != 1) {
        throw MiniAppRejection("mini app source '$source' must have either $MINI_SOURCE or index.html at its root")
    }
    File(sourceDir, MINI_SOURCE).takeIf { it.isFile }?.let(::miniSourceProblem)?.let { throw MiniAppRejection(it) }
    val manifestFile = File(sourceDir, "manifest.json")
    if (!manifestFile.isFile) {
        throw MiniAppRejection("mini app source '$source' has no manifest.json at its root")
    }
    return MiniAppManifests.normalized(MiniAppManifests.parse(manifestFile.readText()))
}

/** Moves every child of [fromDir] except [except] into [toDir] (created first). */
private fun moveChildren(
    fromDir: File,
    toDir: File,
    except: Set<String>,
) {
    toDir.mkdirs()
    fromDir
        .listFiles()
        .orEmpty()
        .filter { it.name !in except }
        .forEach { child ->
            val dest = File(toDir, child.name)
            if (!child.renameTo(dest)) {
                child.copyRecursively(dest)
                child.deleteRecursively()
            }
        }
}

/** kv.json and log.txt exist from the first install on, and survive every later install. */
private fun ensureDataFiles(appDir: File) {
    val kv = File(appDir, "kv.json")
    if (!kv.isFile) kv.writeText("{}")
    val log = File(appDir, "log.txt")
    if (!log.isFile) log.writeText("")
}

/**
 * Install, update, rollback and delete (ADR-0061 Karar 2): a source under
 * files/home/workspace/apps/ is fully validated (paths, manifest, quotas, expectedVersion)
 * before the installed folder is touched, then staged through .incoming and swapped in; the
 * replaced version lands in versions/ and only the last [MiniAppLimits.KEEP_VERSIONS] stay.
 */
class MiniAppInstaller(
    private val store: MiniAppStore,
    private val workspaceApps: File,
    private val hostResolver: McpUrls.HostResolver,
) {
    /** A validated install, ready to [commitInstall]; validation failures throw before this exists. */
    data class PreparedInstall(
        val id: String,
        val manifest: MiniAppManifest,
        val sourceDir: File,
        val fileCount: Int,
        val totalBytes: Long,
        val replacingVersion: String?,
    )

    data class InstalledInfo(
        val id: String,
        val manifest: MiniAppManifest,
        val fileCount: Int,
        val totalBytes: Long,
    )

    fun prepareInstall(
        name: String,
        source: String,
        expectedVersion: String?,
        lookup: (String) -> PhoneTool?,
    ): PreparedInstall {
        val id = store.checkedId(name)
        val sourceDir = resolveSourceDir(workspaceApps, source)
        val scan = scanSource(sourceDir)
        val manifest = manifestIn(sourceDir, source, scan)
        val current = store.entry(id)
        val rejection =
            when {
                manifest.id != id -> "manifest id '${manifest.id}' does not match the install name '$id'"
                else ->
                    MiniAppManifests.validate(manifest, lookup, hostResolver)
                        ?: expectedConflict(id, expectedVersion, current)
                        ?: sameVersionText(id, current, manifest.version)
            }
        rejection?.let { throw MiniAppRejection(it) }
        return PreparedInstall(
            id,
            manifest,
            sourceDir,
            scan.files.size,
            scan.totalBytes,
            current?.manifest?.version,
        )
    }

    fun commitInstall(prepared: PreparedInstall): InstalledInfo {
        val appDir = store.appDirOf(prepared.id)
        appDir.mkdirs()
        File(appDir, "versions").mkdirs()
        val incoming = File(appDir, INCOMING_DIR)
        incoming.deleteRecursively()
        copyAppTree(prepared.sourceDir, incoming)
        prepared.replacingVersion?.let { archiveCurrent(appDir, it) }
        moveChildren(incoming, appDir, emptySet())
        incoming.delete()
        File(appDir, "manifest.json").writeText(MiniAppManifests.encode(prepared.manifest))
        ensureDataFiles(appDir)
        pruneVersions(appDir)
        return InstalledInfo(prepared.id, prepared.manifest, prepared.fileCount, prepared.totalBytes)
    }

    /** Swaps the archived [version] back in; the version it replaces stays archived for a redo. */
    fun rollback(
        id: String,
        version: String,
    ) {
        val checked = store.checkedId(id)
        val current = store.requireEntry(checked)
        val appDir = store.appDirOf(checked)
        val archive = File(File(appDir, "versions"), version)
        val rejection =
            when {
                !MiniAppManifests.validVersion(version) -> "invalid version '$version'"
                current.manifest.version == version -> "mini app '$checked' is already at version $version"
                !archive.isDirectory -> "no saved version $version of mini app '$checked'"
                else -> null
            }
        rejection?.let { throw MiniAppRejection(it) }
        val incoming = File(appDir, INCOMING_DIR)
        incoming.deleteRecursively()
        copyAppTree(archive, incoming)
        archive.deleteRecursively()
        archiveCurrent(appDir, current.manifest.version)
        moveChildren(incoming, appDir, emptySet())
        incoming.delete()
        pruneVersions(appDir)
    }

    fun delete(id: String): Boolean {
        val checked = store.checkedId(id)
        val dir = store.appDirOf(checked)
        return dir.exists() && dir.deleteRecursively()
    }

    /** Parsed manifest in the source folder, for approval summaries; null when unreadable. */
    fun previewManifest(source: String): MiniAppManifest? =
        runCatching {
            val dir = resolveSourceDir(workspaceApps, source)
            MiniAppManifests.parse(File(dir, "manifest.json").readText())
        }.getOrNull()

    /** (file count, total bytes) of the source folder for summaries; null when it fails the scan. */
    fun sourceStats(source: String): Pair<Int, Long>? =
        runCatching {
            val scan = scanSource(resolveSourceDir(workspaceApps, source))
            scan.files.size to scan.totalBytes
        }.getOrNull()

    private fun expectedConflict(
        id: String,
        expectedVersion: String?,
        current: MiniAppStore.Entry?,
    ): String? =
        when {
            expectedVersion == null -> null
            current == null ->
                "no installed version of '$id' matches expectedVersion '$expectedVersion'"
            current.manifest.version != expectedVersion ->
                "expectedVersion '$expectedVersion' conflicts with the installed version " +
                    "${current.manifest.version} of '$id'"
            else -> null
        }

    private fun sameVersionText(
        id: String,
        current: MiniAppStore.Entry?,
        newVersion: String,
    ): String? =
        if (current != null && current.manifest.version == newVersion) {
            "version $newVersion of '$id' is already installed; bump the version in manifest.json"
        } else {
            null
        }

    private fun archiveCurrent(
        appDir: File,
        version: String,
    ) {
        val archive = File(File(appDir, "versions"), version)
        archive.deleteRecursively()
        archive.mkdirs()
        moveChildren(appDir, archive, MINI_APP_RESERVED_TOP)
    }

    private fun pruneVersions(appDir: File) {
        miniAppVersionDirs(appDir)
            .drop(MiniAppLimits.KEEP_VERSIONS)
            .forEach { it.deleteRecursively() }
    }
}
