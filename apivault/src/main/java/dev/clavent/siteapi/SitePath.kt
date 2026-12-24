package dev.clavent.siteapi

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate

/** The three value types a recipe field can hold (ADR-0102). */
@Serializable
enum class FieldType { TEXT, NUMBER, DATE }

/** One step of a [SitePath]: an object key or an array index. */
sealed interface PathStep {
    data class Key(val name: String) : PathStep

    data class Index(val index: Int) : PathStep

    /** `[*]`: every element of an array. Only a rows path may use it, never a field. */
    data object Each : PathStep
}

/**
 * A small JSON path such as `data.items[0].name` (ADR-0102 §2). Anything else (empty segments, odd
 * brackets, overlong paths) is refused by [parse], so a field points at one value per row. A rows path may
 * also hold `[*]` (`leagues[*].matches`), because sites often group their rows.
 */
object SitePath {
    const val MAX_LENGTH = 200
    const val MAX_STEPS = 8
    private const val MAX_INDEX_DIGITS = 4
    private val KEY = Regex("[\\p{L}\\p{N}_$@:\\-]{1,64}")
    private val INDEX = Regex("\\d{1,$MAX_INDEX_DIGITS}")
    private val TURKISH_DATE = Regex("(\\d{2})\\.(\\d{2})\\.(\\d{4})")
    private val ISO_DATE = Regex("\\d{4}-\\d{2}-\\d{2}")
    private val ISO_MOMENT = Regex("(\\d{4}-\\d{2}-\\d{2})[T ](\\d{2}):(\\d{2})(:\\d{2}(\\.\\d{1,9})?)?(Z|[+-]\\d{2}:?\\d{2})?")
    private val MONEY_MARK = Regex("^[%₺$€£]\\s*|\\s*([%₺$€£]|TL|TRY|USD|EUR)$")
    private const val MAX_HOUR = 23
    private const val MAX_MINUTE = 59

    /** Parses [raw]; null when the path is not in the grammar. The empty path is the root. */
    fun parse(raw: String): List<PathStep>? = parseWith(raw, allowEach = false)

    /** Like [parse], with `[*]` allowed. */
    fun parseRows(raw: String): List<PathStep>? = parseWith(raw, allowEach = true)

    private fun parseWith(
        raw: String,
        allowEach: Boolean,
    ): List<PathStep>? {
        if (raw.length > MAX_LENGTH) return null
        val steps = mutableListOf<PathStep>()
        var i = 0
        var expectKey = true
        while (i < raw.length) {
            val c = raw[i]
            when {
                c == '[' -> {
                    val end = raw.indexOf(']', i)
                    if (end < 0) return null
                    val digits = raw.substring(i + 1, end)
                    steps +=
                        when {
                            allowEach && digits == "*" -> PathStep.Each
                            INDEX.matches(digits) -> PathStep.Index(digits.toInt())
                            else -> return null
                        }
                    i = end + 1
                    expectKey = false
                }
                c == '.' -> {
                    if (expectKey) return null
                    i++
                    expectKey = true
                }
                else -> {
                    if (!expectKey) return null
                    val start = i
                    while (i < raw.length && raw[i] != '.' && raw[i] != '[') i++
                    val key = raw.substring(start, i)
                    if (!KEY.matches(key)) return null
                    steps += PathStep.Key(key)
                    expectKey = false
                }
            }
        }
        if (expectKey && raw.isNotEmpty()) return null
        return steps.takeIf { it.size <= MAX_STEPS }
    }

    /** The value at [steps], or null when any step is missing, the wrong container, or JSON null. */
    fun read(
        root: JsonElement,
        steps: List<PathStep>,
    ): JsonElement? {
        var current: JsonElement = root
        for (step in steps) {
            val next: JsonElement? =
                when (step) {
                    is PathStep.Key -> (current as? JsonObject)?.get(step.name)
                    is PathStep.Index -> (current as? JsonArray)?.getOrNull(step.index)
                    PathStep.Each -> null
                }
            current = next ?: return null
        }
        return if (current is JsonNull) null else current
    }

    /** Reads the rows; null when the path does not end at an array of objects. A group without the inner array has no rows. */
    fun rows(
        root: JsonElement,
        steps: List<PathStep>,
    ): List<JsonObject>? {
        val at = steps.indexOf(PathStep.Each)
        if (at < 0) return (read(root, steps) as? JsonArray)?.map { it as? JsonObject ?: return null }
        val groups = read(root, steps.take(at)) as? JsonArray ?: return null
        val rest = steps.drop(at + 1)
        val parts = groups.map { rows(it, rest) }
        return if (groups.isNotEmpty() && parts.all { it == null }) null else parts.filterNotNull().flatten()
    }

    /**
     * A number from a JSON number or from text in either decimal style: `12,5` and `1.234,56` (Turkish)
     * as well as `3.25`; a percent or currency mark at either end is dropped. Null for anything else.
     */
    fun number(primitive: JsonPrimitive): Double? {
        if (!primitive.isString) {
            if (primitive.content == "true" || primitive.content == "false") return null
            return primitive.content.toDoubleOrNull()?.takeIf { it.isFinite() }
        }
        val text = primitive.content.trim().replace(MONEY_MARK, "")
        val normalized = if (text.contains(',')) text.replace(".", "").replace(',', '.') else text
        return normalized.toDoubleOrNull()?.takeIf { it.isFinite() && normalized.isNotEmpty() }
    }

    /** A date in `yyyy-MM-dd` or `dd.MM.yyyy`; null for anything else or an impossible day. */
    fun date(text: String): LocalDate? {
        val trimmed = text.trim()
        val parts =
            when {
                ISO_DATE.matches(trimmed) -> trimmed
                TURKISH_DATE.matches(trimmed) -> {
                    val m = TURKISH_DATE.find(trimmed) ?: return null
                    "${m.groupValues[3]}-${m.groupValues[2]}-${m.groupValues[1]}"
                }
                else -> return null
            }
        return runCatching { LocalDate.parse(parts) }.getOrNull()
    }

    /** A day (`yyyy-MM-dd`) or an ISO moment with its clock and offset kept; null for anything else. */
    fun moment(text: String): String? {
        date(text)?.let { return it.toString() }
        val m = ISO_MOMENT.matchEntire(text.trim()) ?: return null
        val sane = date(m.groupValues[1]) != null && m.groupValues[2].toInt() <= MAX_HOUR && m.groupValues[MINUTE_GROUP].toInt() <= MAX_MINUTE
        return if (sane) text.trim().replace(' ', 'T') else null
    }

    private const val MINUTE_GROUP = 3

    /** The type a value suggests when a candidate is listed; the recipe's own check decides in the end. */
    fun inferType(primitive: JsonPrimitive): FieldType =
        when {
            primitive.isString && moment(primitive.content) != null -> FieldType.DATE
            number(primitive) != null -> FieldType.NUMBER
            else -> FieldType.TEXT
        }
}
