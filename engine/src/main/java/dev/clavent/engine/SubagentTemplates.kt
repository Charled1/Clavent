package dev.clavent.engine

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale

/**
 * One subagent template (Stitch 42): a named preset the parent model may pick for a subagent via the
 * subagent tool's `agent_preset`. [allowedTools] holds engine tool names (a phone tool by its bare id
 * or its `mcp__phone__` name — the engine plugin matches both); empty means unrestricted.
 */
@Serializable
data class SubagentTemplateDef(
    val id: String,
    val name: String,
    val description: String = "",
    val instructions: String,
    val allowedTools: List<String> = emptyList(),
)

/** Why a template did not save; the settings UI maps each kind to its own line. */
enum class SubagentTemplateError {
    BAD_ID,
    BAD_NAME,
    BAD_DESCRIPTION,
    BAD_INSTRUCTIONS,
    BAD_TOOL,
    NOT_FOUND,
    IO,
}

/**
 * The ready-made templates (mockup 42's five cards), with real tool allow-lists. Names, descriptions
 * and instructions here are the model/engine-facing English text; the settings page shows localized
 * strings for the built-ins by id. A subagent can never widen past the main agent: the mode and the
 * policy gate still apply underneath the template's own restriction.
 */
object BuiltinSubagentTemplates {
    val list: List<SubagentTemplateDef> =
        listOf(
            SubagentTemplateDef(
                id = "researcher",
                name = "Researcher",
                description = "Searches the web and summarises what it finds",
                instructions =
                    "You are a research subagent. Gather information from the web " +
                        "and read-only files, cross-check claims against more than one source, " +
                        "and return a concise summary with its sources. Do not modify files " +
                        "or change phone state.",
                allowedTools = listOf("web_search", "web_fetch", "read", "read_image", "glob", "grep"),
            ),
            SubagentTemplateDef(
                id = "budget-analyst",
                name = "Budget analyst",
                description = "Analyses spending and limits",
                instructions =
                    "You analyse the user's budget: spending by category, limits " +
                        "and recurring charges. Report totals and anomalies with figures. " +
                        "Do not add, edit or remove budget records; the main agent owns writes.",
                allowedTools =
                    listOf(
                        "budget_status",
                        "budget_outlook",
                        "budget_balance",
                        "budget_goals",
                        "budget_limit",
                        "budget_recurring",
                        "budget_export",
                        "image_chart",
                    ),
            ),
            SubagentTemplateDef(
                id = "calendar-organizer",
                name = "Calendar organizer",
                description = "Events and free slots on the calendar",
                instructions =
                    "You work on the user's calendar: find free slots and conflicts, " +
                        "and add, move or delete events as the task asks. State exactly " +
                        "what changed in your reply.",
                allowedTools = listOf("calendar_events", "calendar_add", "calendar_update", "calendar_delete"),
            ),
            SubagentTemplateDef(
                id = "document-maker",
                name = "Document maker",
                description = "Produces report and table files",
                instructions =
                    "You produce documents and charts from the material you are given: " +
                        "reports and tables as files. Keep every number exact and name " +
                        "the output file in your reply.",
                allowedTools = listOf("doc_create", "image_chart", "write"),
            ),
            SubagentTemplateDef(
                id = "screen-operator",
                name = "Screen operator",
                description = "Operates apps step by step on screen",
                instructions =
                    "You operate apps on screen step by step: read the screen, act, " +
                        "then read again to confirm the result. Do steps you can predict " +
                        "together with screen_do. Stop and report when the " +
                        "screen does not match expectations; never guess a tap target.",
                allowedTools =
                    listOf(
                        "screen_read",
                        "screen_do",
                        "screen_tap",
                        "screen_type",
                        "screen_scroll",
                        "screen_swipe",
                        "screen_find_text",
                        "screen_wait",
                        "screen_capture",
                        "screen_ocr",
                    ),
            ),
        )

    fun byId(id: String): SubagentTemplateDef? = list.firstOrNull { it.id == id }
}

/**
 * The user's own templates, persisted as JSON where every engine start reads them
 * (`dsh-home/android/subagent-templates.json`, beside the app layer it is rendered into). The file is
 * rewritten only through [upsert]/[delete], which validate first; a missing or corrupt file reads as
 * no user templates, never as a failed engine start. Runs in whichever process edits or launches —
 * the main process writes, the engine process reads at prepare time (like the phone-mcp port file).
 */
class SubagentTemplateStore(
    private val filesDir: File,
) {
    private val file: File get() = fileIn(filesDir)

    fun userTemplates(): List<SubagentTemplateDef> {
        val text = runCatching { if (file.exists()) file.readText() else null }.getOrNull()
        val decoded =
            text?.let { runCatching { json.decodeFromString<List<SubagentTemplateDef>>(it) }.getOrNull() }
        // A hand-edited or older file must not smuggle a builtin id or an unbounded list into the engine.
        return decoded
            .orEmpty()
            .filter { validationError(it) == null && it.id !in BUILTIN_IDS }
            .distinctBy { it.id }
            .take(MAX_TEMPLATES)
    }

    fun all(): List<SubagentTemplateDef> = BuiltinSubagentTemplates.list + userTemplates()

    /** Saves [def] (insert, or edit when its id already exists); null on success, the reason otherwise. */
    fun upsert(def: SubagentTemplateDef): SubagentTemplateError? {
        val invalid =
            validationError(def) ?: if (def.id in BUILTIN_IDS) SubagentTemplateError.BAD_ID else null
        if (invalid != null) return invalid
        val users = userTemplates().toMutableList()
        val normalized =
            def.copy(
                name = def.name.trim(),
                description = def.description.trim(),
                instructions = def.instructions.trim(),
                allowedTools = def.allowedTools.distinct(),
            )
        val at = users.indexOfFirst { it.id == def.id }
        if (at >= 0) users[at] = normalized else users.add(normalized)
        return if (users.size > MAX_TEMPLATES) SubagentTemplateError.BAD_ID else write(users)
    }

    fun delete(id: String): SubagentTemplateError? {
        val users = userTemplates()
        if (users.none { it.id == id }) return SubagentTemplateError.NOT_FOUND
        return write(users.filter { it.id != id })
    }

    fun validationError(def: SubagentTemplateDef): SubagentTemplateError? =
        when {
            !ID_REGEX.matches(def.id) -> SubagentTemplateError.BAD_ID
            def.name.isBlank() || def.name.length > MAX_NAME || def.name.any { it.isISOControl() } ->
                SubagentTemplateError.BAD_NAME
            def.description.length > MAX_DESCRIPTION || def.description.any { it.isISOControl() } ->
                SubagentTemplateError.BAD_DESCRIPTION
            def.instructions.isBlank() || def.instructions.length > MAX_INSTRUCTIONS ||
                def.instructions.any { it.isBadControl() } ->
                SubagentTemplateError.BAD_INSTRUCTIONS
            def.allowedTools.size > MAX_TOOLS ||
                def.allowedTools.any { it.length > MAX_TOOL_LENGTH || !TOOL_REGEX.matches(it) } ->
                SubagentTemplateError.BAD_TOOL
            else -> null
        }

    private fun write(users: List<SubagentTemplateDef>): SubagentTemplateError? {
        return try {
            file.parentFile!!.mkdirs()
            val tmp = File(file.parentFile, ".${file.name}.tmp")
            tmp.writeText(json.encodeToString(users) + "\n")
            Files.move(
                tmp.toPath(),
                file.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
            null
        } catch (ignored: Exception) {
            SubagentTemplateError.IO
        }
    }

    private fun Char.isBadControl(): Boolean = isISOControl() && this != '\n' && this != '\t' && this != '\r'

    companion object {
        const val MAX_TEMPLATES = 64
        const val MAX_NAME = 60
        const val MAX_DESCRIPTION = 240
        const val MAX_INSTRUCTIONS = 8000
        const val MAX_TOOLS = 64
        const val MAX_TOOL_LENGTH = 80
        const val MAX_ID_LENGTH = 40

        val ID_REGEX = Regex("^[a-z][a-z0-9_-]{0,39}$")
        val TOOL_REGEX = Regex("^[A-Za-z][A-Za-z0-9_-]*$")

        private val BUILTIN_IDS = BuiltinSubagentTemplates.list.map { it.id }.toSet()

        private val json =
            Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
            }

        fun fileIn(filesDir: File): File = File(filesDir, "dsh-home/android/subagent-templates.json")

        fun allIn(filesDir: File): List<SubagentTemplateDef> = SubagentTemplateStore(filesDir).all()

        /** A preset id from a display name: Turkish letters fold to ASCII, the rest becomes separators. */
        fun slugify(name: String): String {
            val folded =
                name
                    .lowercase(Locale.ROOT)
                    .replace("i̇", "i")
                    .replace("ş", "s")
                    .replace("ç", "c")
                    .replace("ğ", "g")
                    .replace("ı", "i")
                    .replace("ö", "o")
                    .replace("ü", "u")
            val slug =
                folded
                    .replace(Regex("[^a-z0-9_-]"), "-")
                    .trim('-', '_')
                    .replace(Regex("-+"), "-")
                    .take(MAX_ID_LENGTH)
                    .trim('-', '_')
            return slug.ifEmpty { "template" }.let { if (it.first().isDigit()) "t-$it" else it }
        }
    }
}
