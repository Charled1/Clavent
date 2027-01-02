package dev.clavent.tools.workspace

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Hard caps for a rollback archive; injectable via [workspaceTools] for tests. */
internal const val MAX_ROLLBACK_ENTRIES = 10_000
internal const val MAX_ROLLBACK_TOTAL_BYTES: Long = 512L * 1024 * 1024

/**
 * G3/U5 self-coding workspace tools: the agent snapshots its workspace as a zip archive,
 * rolls back to a snapshot, and keeps release archives — all host-side (no shell, no proot),
 * every entry path-validated before anything is written ([WorkspaceGuard]).
 */
fun workspaceTools(
    root: File,
    maxEntries: Int = MAX_ROLLBACK_ENTRIES,
    maxTotalBytes: Long = MAX_ROLLBACK_TOTAL_BYTES,
): List<PhoneTool> =
    listOf(
        object : SimpleTool(
            "workspace_status",
            "workspace",
            Risk.READ,
            "Show the workspace state: file count and the snapshot and release archives available " +
                "for rollback.\nPolicy: read runs directly.",
            {},
        ) {
            override suspend fun run(args: Args): ToolResult {
                root.mkdirs()
                val snapshots = archiveNames(File(root, "snapshots"))
                val releases = archiveNames(File(root, "releases"))
                val files = workspaceFiles(root).size
                val text =
                    buildString {
                        append("Workspace files: ").append(files).append('\n')
                        append("Snapshots (").append(snapshots.size).append("):")
                        snapshots.forEach { append('\n').append("- ").append(it) }
                        append("\nReleases (").append(releases.size).append("):")
                        releases.forEach { append('\n').append("- ").append(it) }
                    }
                return ToolResult(untrusted("workspace", text), Effect.NO_CHANGE)
            }
        },
        object : SimpleTool(
            "workspace_snapshot",
            "workspace",
            Risk.WRITE,
            "Archive the whole workspace (except snapshots/, releases/ and .git) as a timestamped " +
                "zip under snapshots/, so workspace_rollback can restore it later.\nPolicy: may ask.",
            {},
        ) {
            override suspend fun run(args: Args): ToolResult {
                val archive = createArchive(File(root, "snapshots"), "snapshot")
                return ToolResult("Snapshot written: ${archive.name} (${archive.length()} bytes)", Effect.CHANGED)
            }
        },
        object : SimpleTool(
            "workspace_rollback",
            "workspace",
            Risk.SENSITIVE,
            "Restore the workspace from a named snapshot archive (see workspace_status): files " +
                "created since the snapshot are removed. The archive name is validated and every " +
                "entry path is checked before anything is written.\nPolicy: always asks on the phone.",
            { string("snapshot", "Snapshot archive file name from workspace_status", required = true) },
            needsUnlock = true,
        ) {
            override fun summarize(args: JsonObject): String = "Roll the workspace back to ${(args["snapshot"] as? JsonPrimitive)?.contentOrNull ?: "?"}"

            override suspend fun run(args: Args): ToolResult {
                val name = args.reqStr("snapshot").trim()
                if (!WorkspaceGuard.validSnapshotName(name)) throw ToolArgumentException("invalid snapshot name: $name")
                val archive = File(File(root, "snapshots"), name)
                if (!archive.isFile) return ToolResult("No such snapshot: $name", Effect.FAILED)
                return withContext(Dispatchers.IO) {
                    try {
                        restoreArchive(root, archive, maxEntries, maxTotalBytes)
                        ToolResult("Rolled back to $name", Effect.CHANGED)
                    } catch (e: IllegalArgumentException) {
                        ToolResult("Rollback refused: ${e.message}", Effect.FAILED)
                    } catch (e: IOException) {
                        ToolResult("Rollback failed: ${e.message ?: e.javaClass.simpleName}", Effect.FAILED)
                    }
                }
            }
        },
        object : SimpleTool(
            "workspace_release",
            "workspace",
            Risk.WRITE,
            "Archive the workspace as a release zip under releases/ (keeping only the newest five), " +
                "the durable copy to return to when a change breaks things.\nPolicy: may ask.",
            {},
        ) {
            override suspend fun run(args: Args): ToolResult {
                val archive = createArchive(File(root, "releases"), "release")
                pruneReleases(File(root, "releases"), keep = 5)
                return ToolResult("Release archived: ${archive.name} (${archive.length()} bytes)", Effect.CHANGED)
            }
        },
    )

/** The host-side workspace root for a proot home's shared tree (the tools' root). */
fun workspaceHostRoot(sharedHome: File): File = File(sharedHome, "workspace")

private fun archiveNames(dir: File): List<String> =
    dir.listFiles { f -> f.isFile && f.extension == "zip" }
        .orEmpty()
        .map { it.name }
        .sorted()

/** Workspace files (not the tool-owned dirs, not .git), sorted for stable archives. */
internal fun workspaceFiles(root: File): List<File> {
    root.mkdirs()
    return root.walkTopDown()
        .onEnter { dir -> dir == root || (dir.name !in WorkspaceGuard.OWNED_DIRS && dir.name != ".git") }
        .filter { it.isFile }
        .sortedBy { it.relativeTo(root).invariantSeparatorsPath }
        .toList()
}

private fun createArchive(
    dir: File,
    prefix: String,
): File {
    dir.mkdirs()
    val root = dir.parentFile ?: dir
    val archive = File(dir, "$prefix-${"%019d".format(java.util.Locale.ROOT, System.nanoTime())}.zip")
    ZipOutputStream(archive.outputStream().buffered()).use { zip ->
        for (file in workspaceFiles(root)) {
            val rel = file.relativeTo(root).invariantSeparatorsPath
            zip.putNextEntry(ZipEntry(rel))
            file.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
        }
    }
    return archive
}

private fun pruneReleases(
    dir: File,
    keep: Int,
) {
    val archives =
        dir.listFiles { f -> f.isFile && f.extension == "zip" }
            .orEmpty()
            .sortedByDescending { it.name }
    archives.drop(keep).forEach { it.delete() }
}
