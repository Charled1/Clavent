package dev.clavent.tools.screen

import java.io.File

/**
 * Only files the user attached to the chat may be read by path. [aliases] map the path a proot engine sees
 * (`/root/uploads/…`) to the host folder; the result must still sit, after resolving `..` and symbolic links, inside
 * one of [roots].
 */
object UploadPath {
    fun resolve(
        raw: String,
        roots: List<File>,
        aliases: Map<String, File> = emptyMap(),
    ): File? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val alias = aliases.entries.firstOrNull { trimmed.startsWith(it.key) }
        val candidate = if (alias != null) File(alias.value, trimmed.removePrefix(alias.key)) else File(trimmed)
        val file = runCatching { candidate.canonicalFile }.getOrNull() ?: return null
        if (!file.isFile) return null
        val inside =
            roots.any { root ->
                val base = runCatching { root.canonicalFile }.getOrNull() ?: return@any false
                file.path.startsWith(base.path + File.separator)
            }
        return file.takeIf { inside }
    }
}
