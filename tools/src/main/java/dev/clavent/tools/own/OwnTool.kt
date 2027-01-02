package dev.clavent.tools.own

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.security.MessageDigest
import java.time.LocalDate

/** What a caller has to hand in. [type] is one of [OwnToolRules.TYPES]. */
@Serializable
data class OwnInput(
    val name: String,
    val about: String = "",
    val type: String = "text",
    val needed: Boolean = true,
)

/** One trial before the user saw the tool: the made-up or old job, and whether the tool's own check held. */
@Serializable
data class OwnTry(
    val name: String,
    val ok: Boolean,
    val why: String = "",
)

/**
 * A small tool the agent wrote (ADR-0109): `run(input, phone)` in [code], `check(input, output)` in [check], and [may],
 * the only phone tools it can reach. It is data until the user approves exactly this text ([mark]).
 */
@Serializable
data class OwnTool(
    val id: String,
    val name: String,
    val about: String,
    val inputs: List<OwnInput> = emptyList(),
    val may: List<String> = emptyList(),
    val code: String,
    val check: String,
    val version: Int = 0,
    val writtenAt: Long = 0,
    val tries: List<OwnTry> = emptyList(),
    /** Only made-up proposal inputs. Never capture phone calls as examples. */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val examples: List<OwnSample> = emptyList(),
) {
    /** The mark of everything the user reads before saying yes; version, date and trials are not part of the promise. */
    val mark: String
        get() {
            val read = copy(version = 0, writtenAt = 0, tries = emptyList(), examples = emptyList())
            val hash = MessageDigest.getInstance("SHA-256").digest(json.encodeToString(read).toByteArray())
            return hash.joinToString("") { "%02x".format(it) }
        }

    val reads: List<String> get() = may.filter { it in OwnToolRules.READS }
    val writes: List<String> get() = may.filter { it in OwnToolRules.WRITES }

    internal companion object {
        val json =
            Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
            }
    }
}

/** What a tool of the agent's own may be made of. The lists are code: no prompt, setting or file widens them. */
object OwnToolRules {
    val TYPES = setOf("text", "number", "date", "yes_no", "list")

    /** Reading what is the user's. */
    val PRIVATE_READS =
        setOf(
            "archive_search", "budget_goals", "budget_outlook", "budget_status", "calendar_events", "call_log_read",
            "contact_find", "deposit_list", "document_text", "file_list", "file_read", "file_search", "gallery_list",
            "goal_list", "health_labs", "health_med_list", "health_notes", "health_query", "image_ocr", "notif_read",
            "notif_search", "portfolio_status", "price_alert_list", "saved_search", "sms_read", "task_list", "usage_stats",
        )

    /** A saved recipe for a public page (ADR-0102): its fields are filled by the caller, so it is a way out. */
    const val OUTSIDE = "site_api_call"

    val READS =
        PRIVATE_READS +
            setOf(
                "device_info", "fund_prices", "market_data", "market_price", OUTSIDE, "sports_match", "sports_standings",
                "sports_team", "sports_today",
            )

    /** Records on this phone that the user can undo, and a notification to the user. */
    val WRITES = setOf("budget_add", "calendar_add", "notify_user")

    const val MAX_CODE = 20_000
    const val MAX_NAME = 40
    const val MAX_ABOUT = 200
    const val MAX_INPUTS = 8
    const val MAX_MAY = 6

    private val ID = Regex("[a-z][a-z0-9]*(-[a-z0-9]+)*")
    private val INPUT = Regex("[a-z][a-z0-9_]{0,23}")
    private const val MAX_ID = 32

    /** Null when [tool] may be kept; otherwise what is wrong with it, said to the agent. */
    fun problem(tool: OwnTool): String? = nameProblem(tool) ?: inputProblem(tool.inputs) ?: listProblem(tool.may) ?: codeProblem(tool)

    private fun nameProblem(tool: OwnTool): String? =
        when {
            tool.id.length > MAX_ID || !ID.matches(tool.id) -> "id must be lowercase words joined by hyphens, at most $MAX_ID characters"
            tool.name.isBlank() || tool.name.length > MAX_NAME || '\n' in tool.name -> "name must be one line of at most $MAX_NAME characters"
            tool.about.isBlank() || tool.about.length > MAX_ABOUT || '\n' in tool.about -> "about must be one line of at most $MAX_ABOUT characters"
            else -> null
        }

    private fun inputProblem(inputs: List<OwnInput>): String? {
        val bad = inputs.firstOrNull { !INPUT.matches(it.name) || it.type !in TYPES }
        return when {
            inputs.size > MAX_INPUTS -> "a tool takes at most $MAX_INPUTS inputs"
            inputs.map { it.name }.toSet().size != inputs.size -> "two inputs have the same name"
            bad != null -> "input '${bad.name}': the name must be lowercase and the type one of ${TYPES.joinToString(", ")}"
            else -> null
        }
    }

    private fun listProblem(may: List<String>): String? {
        val closed = may.firstOrNull { it !in READS && it !in WRITES }
        return when {
            closed != null ->
                "'$closed' is closed to a tool of your own. It may read with ${READS.sorted().joinToString(", ")} and write with " +
                    WRITES.sorted().joinToString(", ")
            may.toSet().size != may.size || may.size > MAX_MAY -> "name each phone tool once, at most $MAX_MAY of them"
            OUTSIDE in may && may.any { it in PRIVATE_READS } ->
                "$OUTSIDE cannot be together with a tool that reads the user's own data: it could carry that data out"
            else -> null
        }
    }

    private fun codeProblem(tool: OwnTool): String? =
        when {
            tool.code.length > MAX_CODE || tool.check.length > MAX_CODE -> "code and check may have at most $MAX_CODE characters each"
            !Regex("\\brun\\b").containsMatchIn(tool.code) -> "code must define run(input, phone)"
            !Regex("\\bcheck\\b").containsMatchIn(tool.check) -> "a tool without a check is not kept: check must define check(input, output)"
            tool.may.any { it !in tool.code } -> "the code does not use '${tool.may.first { it !in tool.code }}'; leave it off the list"
            else -> null
        }

    /** Null when [given] fits [inputs]; otherwise which one does not. */
    fun misfit(
        inputs: List<OwnInput>,
        given: JsonObject,
    ): String? {
        val unknown = given.keys.firstOrNull { key -> inputs.none { it.name == key } }
        if (unknown != null) return "this tool has no input '$unknown'"
        return inputs.firstNotNullOfOrNull { input ->
            val value = given[input.name]
            when {
                value == null || value is JsonNull -> if (input.needed) "'${input.name}' is missing: ${input.about}" else null
                !fits(input.type, value) -> "'${input.name}' must be ${say(input.type)}"
                else -> null
            }
        }
    }

    private fun fits(
        type: String,
        value: JsonElement,
    ): Boolean {
        val plain = value as? JsonPrimitive
        return when (type) {
            "list" -> value is JsonArray
            "number" -> plain != null && !plain.isString && plain.doubleOrNull != null
            "yes_no" -> plain != null && !plain.isString && plain.booleanOrNull != null
            "date" -> plain?.contentOrNull?.let { runCatching { LocalDate.parse(it) }.isSuccess } == true
            else -> plain != null && plain.isString
        }
    }

    private fun say(type: String): String =
        when (type) {
            "list" -> "a list"
            "number" -> "a number"
            "yes_no" -> "true or false"
            "date" -> "a day as yyyy-MM-dd"
            else -> "text"
        }
}
