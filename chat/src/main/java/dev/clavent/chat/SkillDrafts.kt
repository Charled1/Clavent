package dev.clavent.chat

import java.io.File
import java.security.MessageDigest

/**
 * E9 (spec 2026-11-28-skill-lifecycle-design): skills the model proposed (`skill_propose`) wait here, in
 * `files/skill-drafts/<name>/SKILL.md`, where no engine looks for skills. Only the user moves one into the engine's
 * folder (`dsh-home/skills`), from Settings; no tool can.
 */
class SkillDrafts(val filesDir: File) {
    data class Draft(val name: String, val description: String, val body: String, val hash: String)

    sealed interface Result

    data object Saved : Result

    enum class Rejected : Result { NAME, DESCRIPTION, BODY }

    enum class Activation { DONE, EXISTS, MISSING, BLOCKED, CHANGED }

    private val root get() = File(filesDir, "skill-drafts")
    private val live get() = File(filesDir, "dsh-home/skills")
    private val disabled get() = File(filesDir, "dsh-home/skills-disabled")

    fun save(
        name: String,
        description: String,
        body: String,
    ): Result {
        if (!valid(name)) return Rejected.NAME
        val desc = description.replace(Regex("\\s+"), " ").trim()
        if (desc.isEmpty() || desc.length > MAX_DESCRIPTION) return Rejected.DESCRIPTION
        if (body.isBlank() || body.length > MAX_BODY) return Rejected.BODY
        val dir = File(root, name)
        dir.deleteRecursively()
        dir.mkdirs()
        File(dir, MARKER).writeText("---\nname: $name\ndescription: $desc\n---\n\n${body.trim()}\n")
        return Saved.also { SkillLibraryStore(filesDir).record(name, SkillSource.PROPOSED) }
    }

    fun list(): List<Draft> =
        root.listFiles { f -> f.isDirectory && valid(f.name) }.orEmpty().mapNotNull { dir ->
            val text = File(dir, MARKER).takeIf { it.isFile }?.readText() ?: return@mapNotNull null
            val end = text.indexOf("\n---\n", startIndex = 4)
            if (!text.startsWith("---\n") || end < 0) return@mapNotNull null
            val desc = text.substring(4, end).lines().firstOrNull { it.startsWith("description: ") }?.removePrefix("description: ").orEmpty()
            Draft(dir.name, desc, text.substring(end + 5).trim(), sha12(text))
        }.sortedBy { it.name }

    /** [save] plus the library record: where this draft came from (proposed, imported, bundled). */
    fun save(
        name: String,
        description: String,
        body: String,
        source: SkillSource,
    ): Result {
        val result = save(name, description, body)
        if (result == Saved) SkillLibraryStore(filesDir).record(name, source)
        return result
    }

    fun delete(name: String): Boolean = valid(name) && File(root, name).let { it.isDirectory && it.deleteRecursively() }

    /**
     * Moves the draft into the engine's skill folder; a skill of that name (on or off) is replaced only on [overwrite].
     * [read] is the hash of the text the user had on the screen: a yes is for that text, not for a name the model can refill.
     */
    fun activate(
        name: String,
        overwrite: Boolean,
        read: String,
    ): Activation {
        if (!valid(name)) return Activation.MISSING
        val draft = File(root, name)
        val text = File(draft, MARKER).takeIf { it.isFile }?.readText() ?: return Activation.MISSING
        if (sha12(text) != read) return Activation.CHANGED
        val target = File(live, name)
        val off = File(disabled, name)
        if (target.exists() || off.exists()) {
            if (!overwrite) return Activation.EXISTS
            target.deleteRecursively()
            off.deleteRecursively()
        }
        live.mkdirs()
        if (!draft.renameTo(target)) {
            draft.copyRecursively(target, overwrite = true)
            draft.deleteRecursively()
        }
        return Activation.DONE
    }

    private fun valid(name: String) = NAME.matches(name)

    private fun sha12(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }.take(12)

    companion object {
        const val MAX_BODY = 20_000
        const val MAX_DESCRIPTION = 300
        private const val MARKER = "SKILL.md"
        private val NAME = Regex("[A-Za-z0-9_-]{1,40}")
    }
}
