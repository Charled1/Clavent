package dev.clavent.chat

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

data class Skill(
    val name: String,
    val description: String?,
    val enabled: Boolean,
    val managed: Boolean,
)

/**
 * The DSH skills the Settings page manages (İş 5). A skill is turned off by moving its folder to the `skills-disabled`
 * folder next to its root, which the engine never scans; turning it on moves it back. Folders that resolve outside
 * their root (links) are never listed, moved or deleted.
 */
class SkillShelf(
    val filesDir: File,
    private val managed: Set<String> = SkillLibrary.BUNDLED_MANAGED,
) {
    private data class Found(val name: String, val dir: File, val root: File, val enabled: Boolean)

    private fun roots(): List<File> =
        listOf(
            File(filesDir, "dsh-home/skills"),
            File(filesDir, "home/.dsh/skills"),
            File(filesDir, "home/.agents/skills"),
        )

    private fun disabledOf(root: File) = File(root.parentFile, "skills-disabled")

    private fun found(): List<Found> =
        roots().flatMap { root -> scan(root, root, true) + scan(disabledOf(root), root, false) }
            .distinctBy { it.name }

    private fun scan(
        dir: File,
        root: File,
        enabled: Boolean,
    ): List<Found> {
        if (!dir.isDirectory) return emptyList()
        val real = runCatching { dir.toPath().toRealPath() }.getOrNull() ?: return emptyList()
        return dir.listFiles { f -> f.isDirectory }.orEmpty().mapNotNull { d ->
            val marker = File(d, "SKILL.md")
            if (!marker.isFile || !inside(real.toFile(), d) || !inside(real.toFile(), marker)) null else Found(d.name, d, root, enabled)
        }
    }

    fun list(): List<Skill> =
        found().map { Skill(it.name, description(File(it.dir, "SKILL.md")), it.enabled, it.name in managed) }.sortedBy { it.name }

    fun setEnabled(
        name: String,
        on: Boolean,
    ): Boolean {
        val f = found().firstOrNull { it.name == name } ?: return false
        if (f.enabled == on) return false
        val target = File(if (on) f.root else disabledOf(f.root), name)
        if (target.exists()) return false
        target.parentFile?.mkdirs()
        return f.dir.renameTo(target)
    }

    fun delete(name: String): Boolean {
        if (name in managed) return false
        val f = found().firstOrNull { it.name == name } ?: return false
        return f.dir.deleteRecursively()
    }

    /** The full SKILL.md text of a listed skill (on or off), for the detail view; null when not listed. */
    fun content(name: String): String? {
        val f = found().firstOrNull { it.name == name } ?: return null
        val marker = File(f.dir, "SKILL.md")
        // C-2: re-verify containment immediately before reading (the scan check alone leaves a
        // window for a swapped-in symlink) and refuse to follow links at the marker itself.
        return runCatching {
            val containing = if (f.enabled) f.root else disabledOf(f.root)
            val root = containing.toPath().toRealPath()
            check(inside(root.toFile(), f.dir) && inside(root.toFile(), marker))
            check(!Files.isSymbolicLink(marker.toPath()))
            Files.newInputStream(marker.toPath(), LinkOption.NOFOLLOW_LINKS)
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
        }.getOrNull()
    }

    private fun inside(
        root: File,
        file: File,
    ): Boolean = runCatching { file.toPath().toRealPath().startsWith(root.toPath()) }.getOrDefault(false)

    private fun description(md: File): String? {
        val lines = runCatching { md.useLines { it.take(40).toList() } }.getOrDefault(emptyList())
        if (lines.firstOrNull()?.trim() != "---") return null
        val front = lines.drop(1).takeWhile { it.trim() != "---" }
        val raw = front.firstOrNull { it.trimStart().startsWith("description:") }?.substringAfter("description:")?.trim() ?: return null
        return raw.removeSurrounding("\"").removeSurrounding("'").take(MAX_DESCRIPTION).ifBlank { null }
    }

    private companion object {
        const val MAX_DESCRIPTION = 200
    }
}
