package dev.clavent.chat

import java.io.File

data class SkillEntry(
    val name: String,
    val directory: File,
)

/**
 * Read-only catalog of the embedded dsh engine's skill roots (the bundled shelf, the user's own
 * skills and the shared agents folder).
 */
class SkillCatalog(
    private val filesDir: File,
) {
    fun scan(): List<SkillEntry> =
        buildList {
            addAll(scanDirectories(File(filesDir, "dsh-home/skills")))
            addAll(scanDirectories(File(filesDir, "home/.dsh/skills")))
            addAll(scanDirectories(File(filesDir, "home/.agents/skills")))
        }
            .sortedWith(compareBy<SkillEntry> { it.name }.thenBy { it.directory.path })
            .distinctBy { it.name }

    /** The bundled skill directory; the engine reads it and Settings manages it. */
    fun destination(): File = File(filesDir, "dsh-home/skills")

    /** Install location visible to the engine; dsh-home itself is protected from engine writes. */
    fun writableDestination(): File = File(filesDir, "home/.dsh/skills")

    private fun scanDirectories(root: File): List<SkillEntry> {
        if (!root.isDirectory) return emptyList()
        val canonicalRoot = runCatching { root.toPath().toRealPath() }.getOrNull() ?: return emptyList()
        return root.listFiles { file -> file.isDirectory }.orEmpty().mapNotNull { dir ->
            val marker = dir.listFiles { file -> file.name == "SKILL.md" && file.isFile }?.firstOrNull()
            if (marker == null || !inside(canonicalRoot.toFile(), dir) || !inside(canonicalRoot.toFile(), marker)) return@mapNotNull null
            SkillEntry(dir.name, dir)
        }
    }

    private fun inside(
        root: File,
        file: File,
    ): Boolean =
        runCatching {
            val path = file.toPath().toRealPath()
            path.startsWith(root.toPath())
        }.getOrDefault(false)
}
