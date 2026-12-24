package dev.clavent.chat

import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolRisks
import dev.clavent.policy.AutoPolicy
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** Where a skill in the library came from: shipped with the app, picked as a file, or proposed by the agent. */
enum class SkillSource { BUNDLED, IMPORTED, PROPOSED, UNKNOWN }

/** Enabled in the engine, parked in `skills-disabled`, or still only a draft awaiting review. */
enum class SkillLibraryState { ENABLED, DISABLED, DRAFT }

/** One tool a skill names: its live risk when graded, whether it always asks, and whether it is registered at all. */
data class SkillToolUse(
    val name: String,
    val risk: Risk?,
    val cardRequired: Boolean,
    val known: Boolean,
)

/** What a skill's text asks for: every named tool, the highest risk among them, and what blocks enabling. */
data class SkillAssessment(
    val tools: List<SkillToolUse>,
    val risk: Risk,
    val canEnable: Boolean,
    val unknownTools: List<String>,
)

/** One library row: an installed skill (on or off) or a draft, with source, tools and computed risk. */
data class SkillLibraryItem(
    val name: String,
    val description: String,
    val source: SkillSource,
    val state: SkillLibraryState,
    val managed: Boolean,
    val body: String,
    val hash: String?,
    val tools: List<SkillToolUse>,
    val risk: Risk,
    val canEnable: Boolean,
    val unknownTools: List<String>,
) {
    val bundled: Boolean get() = source == SkillSource.BUNDLED || managed && name in SkillLibrary.BUNDLED_MANAGED
}

/**
 * Reads the tools a skill declares or uses from its text: a front-matter `tools:` line, then backticked
 * tool names (the form the bundled skills and `vadeli-analiz` write), with an `mcp__phone__` prefix
 * unwrapped. Plain prose is not a declaration, so a warning word in a sentence never becomes a tool.
 */
object SkillTools {
    private val BACKTICKS = Regex("`([^`]+)`")
    private val WORD = Regex("[A-Za-z][A-Za-z0-9_]*")

    fun extract(text: String): List<String> = (frontMatterTools(text) + backtickedTools(text)).distinct()

    fun assess(
        text: String,
        riskOf: (String) -> Risk?,
        known: (String) -> Boolean = { riskOf(it) != null },
    ): SkillAssessment {
        val tools =
            extract(text).map { name ->
                val risk = riskOf(name)
                SkillToolUse(
                    name = name,
                    risk = risk,
                    cardRequired = name in AutoPolicy.CARD_REQUIRED,
                    known = known(name) || risk != null,
                )
            }
        val unknown = tools.filter { !it.known }.map { it.name }
        return SkillAssessment(
            tools = tools,
            risk = tools.mapNotNull { it.risk }.maxByOrNull { it.ordinal } ?: Risk.READ,
            canEnable = unknown.isEmpty(),
            unknownTools = unknown,
        )
    }

    private fun frontMatterTools(text: String): List<String> {
        val lines = text.lines()
        val end =
            if (lines.firstOrNull()?.trim() != "---") {
                -1
            } else {
                lines.drop(1).indexOfFirst { it.trim() == "---" }
            }
        return if (end < 0) {
            emptyList()
        } else {
            lines.subList(1, end + 1)
                .firstOrNull { it.trimStart().startsWith("tools:") }
                ?.substringAfter(':')
                ?.split(',', ' ', '\t')
                .orEmpty()
                .mapNotNull { normalize(it.trim().trim('`', '"', '\'')) }
        }
    }

    private fun backtickedTools(text: String): List<String> =
        BACKTICKS.findAll(text).flatMap { match ->
            match.groupValues[1].split(Regex("\\s+")).mapNotNull { normalizeWord(it) }
        }.toList()

    private fun normalizeWord(raw: String): String? {
        val word = raw.trim(',', '.', ';', ':', '(', ')', '[', ']', '"', '\'', '`')
        val normalized = normalize(word) ?: return null
        // Prose code spans (`bash`, `SKILL.md` neighbours) are not tool declarations: a backticked
        // phone tool is snake_case with an underscore, or carries the mcp__phone__ prefix.
        return if (word.startsWith("mcp__") || '_' in normalized) normalized else null
    }

    private fun normalize(word: String): String? {
        val forbidden = listOf('*', '/', '.').any { it in word }
        if (word.isEmpty() || forbidden) return null
        val stripped = word.removePrefix("mcp__phone__")
        return stripped.takeIf { WORD.matches(it) }
    }
}

/**
 * The library's memory, in `filesDir/skill-library.json`: each skill's source and which bundled
 * starters were already offered, so a starter the user deleted as a draft is never resurrected.
 * Sources are recorded by [SkillDrafts.save] (proposed, imported, bundled) and by the seeding below.
 */
class SkillLibraryStore(private val filesDir: File) {
    @Serializable
    private data class Persist(
        val sources: Map<String, String> = emptyMap(),
        val seededBundled: List<String> = emptyList(),
    )

    private val file: File get() = File(filesDir, FILE_NAME)

    @Synchronized
    fun sourceOf(name: String): SkillSource? {
        val raw = read().sources[name] ?: return null
        return runCatching { SkillSource.valueOf(raw) }.getOrNull()
    }

    @Synchronized
    fun record(
        name: String,
        source: SkillSource,
    ) {
        val current = read()
        write(current.copy(sources = current.sources + (name to source.name)))
    }

    @Synchronized
    fun isSeeded(name: String): Boolean = name in read().seededBundled

    /**
     * Offers each bundled starter once, as a draft: a name already seeded, drafted or installed is
     * skipped for good, so deleting the draft is the user's last word on that starter.
     */
    @Synchronized
    fun seedBundled(
        previews: List<SkillImport.Preview>,
        drafts: SkillDrafts,
        installedNames: Set<String>,
    ): List<String> {
        val seeded = mutableListOf<String>()
        previews.forEach { preview ->
            if (isSeeded(preview.name)) return@forEach
            val current = read()
            write(current.copy(seededBundled = current.seededBundled + preview.name))
            when {
                preview.name in installedNames -> {
                    if (sourceOf(preview.name) == null) record(preview.name, SkillSource.BUNDLED)
                }
                drafts.list().any { it.name == preview.name } -> Unit
                drafts.save(
                    preview.name,
                    preview.description,
                    preview.body,
                    SkillSource.BUNDLED,
                ) == SkillDrafts.Saved -> seeded += preview.name
            }
        }
        return seeded
    }

    private fun read(): Persist {
        val decoded = runCatching { Json.decodeFromString(Persist.serializer(), file.readText()) }.getOrNull()
        return decoded ?: Persist()
    }

    private fun write(persist: Persist) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(Json.encodeToString(Persist.serializer(), persist))
        }
    }

    private companion object {
        const val FILE_NAME = "skill-library.json"
    }
}

/** The library list the Settings page and `skill_list` share: installed skills first, then drafts. */
object SkillLibrary {
    val BUNDLED_STARTER_NAMES = setOf("sabah-ozeti", "fatura-kontrolu", "mesaj-taslagi", "bildirim-ayiklama")

    /** Skills the app ships and owns: they toggle and disable, but never hard-delete. */
    val BUNDLED_MANAGED: Set<String> =
        BUNDLED_STARTER_NAMES + "vadeli-analiz" + "api-servis-tanimi" + "spor-kaynagi" +
            "otomasyon-kurucu" + "belge-olusturucu"

    fun items(
        filesDir: File,
        riskOf: (String) -> Risk? = { ToolRisks.riskOf(it) },
    ): List<SkillLibraryItem> {
        val shelf = SkillShelf(filesDir)
        val store = SkillLibraryStore(filesDir)
        val known: (String) -> Boolean = { it in AutoPolicy.AUTO_OK || it in AutoPolicy.CARD_REQUIRED }
        val installed =
            shelf.list().map { skill ->
                val body = shelf.content(skill.name).orEmpty()
                val assessed = SkillTools.assess(body, riskOf, known)
                val source =
                    store.sourceOf(skill.name)
                        ?: if (skill.managed) SkillSource.BUNDLED else SkillSource.UNKNOWN
                SkillLibraryItem(
                    name = skill.name,
                    description = skill.description.orEmpty(),
                    source = source,
                    state = if (skill.enabled) SkillLibraryState.ENABLED else SkillLibraryState.DISABLED,
                    managed = skill.managed,
                    body = body,
                    hash = null,
                    tools = assessed.tools,
                    risk = assessed.risk,
                    canEnable = assessed.canEnable,
                    unknownTools = assessed.unknownTools,
                )
            }
        val drafts =
            SkillDrafts(filesDir).list().map { draft ->
                val assessed = SkillTools.assess(draft.body, riskOf, known)
                SkillLibraryItem(
                    name = draft.name,
                    description = draft.description,
                    source = store.sourceOf(draft.name) ?: SkillSource.PROPOSED,
                    state = SkillLibraryState.DRAFT,
                    managed = draft.name in BUNDLED_MANAGED,
                    body = draft.body,
                    hash = draft.hash,
                    tools = assessed.tools,
                    risk = assessed.risk,
                    canEnable = assessed.canEnable,
                    unknownTools = assessed.unknownTools,
                )
            }
        return installed + drafts
    }
}
