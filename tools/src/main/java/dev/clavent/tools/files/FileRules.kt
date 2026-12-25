package dev.clavent.tools.files

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

/**
 * Where the file tools may go (tool set, PLAN §2): shared storage only, never other apps' private folders
 * (Android/data, Android/obb) or anything outside it. Deleting moves to a trash folder so it can be undone.
 * Pure Java file logic, unit tested on a temporary folder standing in for /storage/emulated/0.
 */
class FileRules(root: File) {
    val root: File = root.canonicalFile
    val trashDir = File(this.root, TRASH)

    /** A user path (absolute /sdcard/…, /storage/emulated/0/… or relative to shared storage) → file, or null if refused. */
    fun resolve(path: String): File? {
        val p = path.trim().let { if (it == "/" || it.isEmpty()) "." else it }
        val rel =
            ALIASES.firstOrNull { p == it || p.startsWith("$it/") }?.let { p.removePrefix(it).trimStart('/') }
                ?: if (p.startsWith("/")) return null else p
        val f = runCatching { AgentFolder.current(File(root, rel).canonicalFile) }.getOrNull() ?: return null
        if (f != root && !f.path.startsWith(root.path + File.separator)) return null
        val inside = f.relativeTo(root).invariantSeparatorsPath
        if (PRIVATE.any { inside == it || inside.startsWith("$it/") }) return null
        return f
    }

    /** Why [f] may not be deleted, or null. The root and the standard top folders themselves stay. */
    fun deleteRefusal(f: File): String? =
        when {
            f == root -> "the whole shared storage"
            f.parentFile?.canonicalFile == root && f.isDirectory && f.name in STANDARD -> "the standard folder ${f.name}"
            f == trashDir -> "the trash itself"
            else -> null
        }

    /** Moves [f] into the trash under a time-stamped name; returns where it went. */
    fun trash(
        f: File,
        now: Long = System.currentTimeMillis(),
    ): File {
        val rel = f.canonicalFile.relativeTo(root).invariantSeparatorsPath
        val target = File(trashDir, "$now/$rel")
        target.parentFile?.mkdirs()
        if (!f.renameTo(target)) {
            f.copyRecursively(target, overwrite = false)
            f.deleteRecursively()
        }
        return target
    }

    /** Puts a trashed file back where it came from; refuses to overwrite. */
    fun restore(trashed: File): File {
        val inTrash = trashed.canonicalFile.relativeTo(trashDir).invariantSeparatorsPath
        val original = File(root, inTrash.substringAfter('/'))
        require(!original.exists()) { "${original.path} exists again; move it away first" }
        original.parentFile?.mkdirs()
        if (!trashed.renameTo(original)) {
            trashed.copyRecursively(original)
            trashed.deleteRecursively()
        }
        return original
    }

    /** Files and folders under [dir] whose name contains [query] (case-insensitive), at most [limit], trash skipped. */
    fun search(
        dir: File,
        query: String,
        limit: Int,
    ): List<File> =
        dir.walkTopDown()
            .onEnter { it != trashDir && resolve(it.relativeTo(root).invariantSeparatorsPath.ifEmpty { "." }) != null }
            .filter { it != dir && it.name.contains(query, ignoreCase = true) }
            .take(limit)
            .toList()

    companion object {
        const val TRASH = ".clavent-trash"
        private val ALIASES = listOf("/sdcard", "/storage/emulated/0", "/storage/self/primary")
        private val PRIVATE = listOf("Android/data", "Android/obb")
        private val STANDARD = setOf("DCIM", "Download", "Documents", "Pictures", "Movies", "Music", "Podcasts", "Alarms", "Ringtones", "Notifications", "Android", "Recordings", TRASH)
    }
}

/** ADR-0047 R26: what file_write does to a text file's content. [line] is 1-based for insert_at. */
object FileEdit {
    val MODES = listOf("replace", "append", "insert_at")

    fun apply(
        old: String?,
        mode: String,
        text: String,
        line: Int?,
    ): String =
        when (mode) {
            "replace" -> text
            "append" -> if (old.isNullOrEmpty()) text else old.removeSuffix("\n") + "\n" + text
            "insert_at" -> {
                val lines = old.orEmpty().removeSuffix("\n").let { if (it.isEmpty()) emptyList() else it.split("\n") }
                require(line != null && line in 1..lines.size + 1) { "line must be 1..${lines.size + 1}" }
                (lines.take(line - 1) + text + lines.drop(line - 1)).joinToString("\n")
            }
            else -> throw IllegalArgumentException("mode must be one of ${MODES.joinToString()}")
        }
}

/** ADR-0047: file_write without Android, so it can be tested; the tool adds permission, undo and the result text. */
object FileWriteOps {
    const val MAX_CHARS = 200_000

    /** Old text kept for undo only up to this size; a bigger file gives no undo token. */
    const val UNDO_MAX_CHARS = 256_000

    sealed interface Outcome {
        data class Written(val file: File, val previous: String?, val content: String) : Outcome

        data class Refused(val code: String, val message: String) : Outcome
    }

    private sealed interface Plan {
        data class Go(val file: File, val previous: String?, val content: String) : Plan

        data class No(val code: String, val message: String) : Plan
    }

    private fun plan(
        rules: FileRules,
        path: String,
        text: String,
        mode: String,
        line: Int?,
        overwrite: Boolean,
    ): Plan {
        val f = rules.resolve(path) ?: return Plan.No("REFUSED", "$path is outside shared storage or inside another app's private folder")
        if (f.isDirectory) return Plan.No("REFUSED", "$path is a folder")
        if (f.name == FileRules.TRASH || f.path.startsWith(rules.trashDir.path)) return Plan.No("REFUSED", "the trash is not written to")
        if (text.length > MAX_CHARS) return Plan.No("INVALID_ARGUMENT", "text is longer than $MAX_CHARS characters")
        val previous =
            if (f.isFile) {
                val head = f.inputStream().use { s -> ByteArray(minOf(4_096L, f.length()).toInt()).also { s.read(it) } }
                if (head.any { it == 0.toByte() }) return Plan.No("REFUSED", "$path is a binary file")
                f.readText()
            } else {
                null
            }
        if (previous != null && mode == "replace" && !overwrite) return Plan.No("ALREADY_EXISTS", "$path exists; give overwrite=true to replace it, or use append / insert_at")
        val content =
            try {
                FileEdit.apply(previous, mode, text, line)
            } catch (e: IllegalArgumentException) {
                return Plan.No("INVALID_ARGUMENT", e.message ?: "bad mode or line")
            }
        return Plan.Go(f, previous, content)
    }

    fun write(
        rules: FileRules,
        path: String,
        text: String,
        mode: String,
        line: Int?,
        overwrite: Boolean,
    ): Outcome =
        when (val p = plan(rules, path, text, mode, line, overwrite)) {
            is Plan.No -> Outcome.Refused(p.code, p.message)
            is Plan.Go -> {
                p.file.parentFile?.mkdirs()
                p.file.writeText(p.content)
                Outcome.Written(p.file, p.previous, p.content)
            }
        }

    fun preview(
        rules: FileRules,
        path: String,
        text: String,
        mode: String,
        line: Int?,
        overwrite: Boolean,
    ): String =
        when (val p = plan(rules, path, text, mode, line, overwrite)) {
            is Plan.No -> "${p.code}: ${p.message}"
            is Plan.Go ->
                when {
                    p.previous == null -> "would create $path (${p.content.length} characters)"
                    mode == "replace" -> "would replace $path (${p.previous.length} → ${p.content.length} characters)"
                    else -> "would $mode in $path (${p.previous.length} → ${p.content.length} characters)"
                }
        }

    /** The call that undoes [w]: delete a created file (to the trash), or write the old text back. */
    fun inverse(
        w: Outcome.Written,
        shownPath: String,
    ): Pair<String, JsonObject>? {
        if (w.previous == null) return "file_delete" to kotlinx.serialization.json.buildJsonObject { put("path", shownPath) }
        if (w.previous.length > UNDO_MAX_CHARS) return null
        return "file_write" to
            kotlinx.serialization.json.buildJsonObject {
                put("path", shownPath)
                put("text", w.previous)
                put("mode", "replace")
                put("overwrite", true)
            }
    }

    private fun JsonObjectBuilder.put(
        k: String,
        v: String,
    ) = put(k, JsonPrimitive(v))

    private fun JsonObjectBuilder.put(
        k: String,
        v: Boolean,
    ) = put(k, JsonPrimitive(v))
}
