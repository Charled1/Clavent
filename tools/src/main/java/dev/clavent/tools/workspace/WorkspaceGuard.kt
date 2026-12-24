package dev.clavent.tools.workspace

import java.io.File

/**
 * G3/U5 workspace guard: the agent may snapshot, roll back and archive its own workspace, but
 * every path is validated before anything is written. The workspace is host-side storage
 * (`<sharedHome>/workspace` on the app side, `/root/shared/workspace` in proot); the tools
 * archive it with plain zip files, so no shell (and no proot binary) is involved.
 */
object WorkspaceGuard {
    /** Top-level directory names the tools own: never archived, never wiped by a rollback. */
    val OWNED_DIRS = setOf("snapshots", "releases")

    /**
     * [rel] resolved under [root], canonicalised; null when it is blank, absolute-outside, or
     * escapes the root through ".." or a symlink. The root itself counts as inside.
     */
    fun resolveInWorkspace(
        root: File,
        rel: String,
    ): File? {
        if (rel.isBlank()) return null
        val rootCanon = root.canonicalFile
        val candidate = File(root, rel).canonicalFile
        val rootPath = rootCanon.path
        return candidate.takeIf { it.path == rootPath || it.path.startsWith(rootPath + File.separator) }
    }

    /** A snapshot file name safe to use: a plain "*.zip" name, no separators or traversal. */
    fun validSnapshotName(name: String): Boolean =
        name.endsWith(".zip") && name.none { it == '/' || it == '\\' } && !name.startsWith('.') && ".." !in name

    /**
     * True when a normalised snapshot entry path must be refused: it lies under a tool-owned
     * top-level directory ([OWNED_DIRS]) or under a `.git` directory at any depth.
     * [relativePath] must already be normalised against the workspace root (no "..").
     */
    fun isRefusedSnapshotEntry(relativePath: String): Boolean {
        val segments = relativePath.split('/', '\\').filter { it.isNotEmpty() && it != "." }
        return segments.firstOrNull() in OWNED_DIRS || ".git" in segments
    }

    /** True when [file] lives directly under one of the tool-owned directories of [root]. */
    fun isOwnedDir(
        root: File,
        file: File,
    ): Boolean {
        val rel = file.canonicalFile.relativeToOrNull(root.canonicalFile) ?: return false
        return rel.split(File.separatorChar).firstOrNull() in OWNED_DIRS
    }
}

private fun File.relativeToOrNull(base: File): String? =
    try {
        relativeTo(base).path
    } catch (_: IllegalArgumentException) {
        null
    }

/** [rel] resolved under [root] (see [WorkspaceGuard]); top-level form used by the tools and tests. */
fun resolveInWorkspace(
    root: File,
    rel: String,
): File? = WorkspaceGuard.resolveInWorkspace(root, rel)
