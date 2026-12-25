package dev.clavent.futures

import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.pow

@Serializable
data class Lesson(
    val id: String,
    val tradeId: String,
    val kind: Kind,
    val symbol: String,
    val setup: String,
    val text: String,
    val why: String,
    val tags: List<String>,
    val createdAt: Long,
    val marketNote: String,
    val contextId: String? = null,
    /** One short human sentence distilled from this lesson; null on lessons written before distillation. */
    val summary: String? = null,
    /** Structured per-rule gate judgements; empty on old lessons (their tags are parsed instead). */
    val gateVerdicts: List<GateVerdict> = emptyList(),
)

/**
 * The sentence a lesson shows with: its distilled summary, else the raw note
 * cleaned of ids, timestamps and float noise.
 */
fun Lesson.displaySummary(): String {
    val stored = summary?.takeIf { it.isNotBlank() }?.let { LessonText.clean(it) }.orEmpty()
    return stored.ifBlank { LessonText.clean(text).ifBlank { LessonText.clean(why) } }
}

/**
 * Fallback cleaner for raw lesson text written before summaries existed: trade UUIDs and ISO timestamps
 * go away, and long float artefacts (`-15.863924999999982`) round to a sensible precision. Small prices
 * keep their digits; only the noise beyond the shown precision is rounded.
 */
object LessonText {
    private const val SMALL_PRICE_MIN = 0.01
    private const val MEDIUM_SCALE = 4
    private const val TINY_SCALE = 8
    private val UUID_TOKEN =
        Regex(
            """(?:[A-Za-z][A-Za-z0-9]*-)?[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}""" +
                """-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}""",
        )
    private val ISO_TIME =
        Regex("""\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2})?(\.\d+)?(Z|[+-]\d{2}:?\d{2})?""")
    private val LONG_FLOAT = Regex("""-?\d+\.\d{7,}""")

    fun clean(raw: String): String {
        val withoutIds = UUID_TOKEN.replace(raw, "")
        val withoutTimes = ISO_TIME.replace(withoutIds, "")
        val rounded = LONG_FLOAT.replace(withoutTimes) { match -> round(match.value) }
        val spaced = rounded.replace(Regex("""\s+"""), " ").replace(Regex("""\s+([,.;:!?])"""), "$1")
        return spaced.trim().trim('·', '-', ',').trim()
    }

    private fun round(text: String): String {
        val value = text.toDoubleOrNull() ?: return text
        val scale =
            when {
                abs(value) >= 1.0 -> 2
                abs(value) >= SMALL_PRICE_MIN -> MEDIUM_SCALE
                else -> TINY_SCALE
            }
        return BigDecimal.valueOf(value)
            .setScale(scale, RoundingMode.HALF_UP)
            .stripTrailingZeros()
            .toPlainString()
    }
}

/**
 * How much trade evidence stands behind a lesson: related closed trades,
 * their span in days, and a confidence level.
 */
enum class LessonConfidence {
    LOW,
    MEDIUM,
    HIGH,
    ;

    /** Filled confidence dots out of three. */
    val dots: Int get() = ordinal + 1
}

data class LessonEvidence(
    val trades: Int,
    val spanDays: Int,
    val confidence: LessonConfidence,
)

/** How often each lesson was named as used, by proposals, rule changes and older rule cards (the application trace). */
object LessonUsage {
    fun counts(
        proposals: List<Proposal>,
        cards: List<Card>,
        changes: List<RuleChange> = emptyList(),
    ): Map<String, Int> {
        val counts = mutableMapOf<String, Int>()

        fun add(ids: List<String>) {
            ids.toSet().forEach { counts[it] = (counts[it] ?: 0) + 1 }
        }
        proposals.forEach { add(it.lessonsUsed) }
        changes.forEach { add(it.lessonsUsed) }
        cards.forEach { card ->
            when (card) {
                is Card.Promote -> add(card.lessonsUsed)
                is Card.Threshold -> add(card.lessonsUsed)
                is Card.NewRule -> add(card.lessonsUsed)
                is Card.Demote -> add(card.lessonsUsed)
                is Card.StopAdvice -> Unit
                is Card.PositionAction -> Unit
                is Card.SettingChange -> Unit
            }
        }
        return counts
    }
}

object Lessons {
    const val HALF_LIFE_DAYS = 60
    private const val HIGH_MIN_TRADES = 10
    private const val MEDIUM_MIN_TRADES = 5
    private const val DAY_MS = 24.0 * 60.0 * 60.0 * 1_000.0

    /**
     * Evidence for [lesson]: closed trades of the same kind and setup (same symbol when the setup is
     * blank) that closed no later than the lesson was written. The source trade must also have a reconciled outcome.
     */
    fun evidence(
        lesson: Lesson,
        positions: List<Position>,
    ): LessonEvidence {
        val sameSetup = lesson.setup.isNotBlank()
        val related =
            positions.filter { p ->
                val closed = p.closedAt
                val matched =
                    if (sameSetup) {
                        p.setup.equals(lesson.setup, ignoreCase = true)
                    } else {
                        p.symbol.equals(lesson.symbol, ignoreCase = true)
                    }
                p.contextId == lesson.contextId && p.kind == lesson.kind && p.hasReviewableOutcome() && closed != null &&
                    closed <= lesson.createdAt && (p.id == lesson.tradeId || matched)
            }
        val trades = related.distinctBy { it.id }.size
        val first = related.mapNotNull { it.closedAt }.minOrNull()
        val spanDays = if (first == null) 0 else (((lesson.createdAt - first) / DAY_MS).toInt()).coerceAtLeast(0)
        val confidence =
            when {
                trades >= HIGH_MIN_TRADES -> LessonConfidence.HIGH
                trades >= MEDIUM_MIN_TRADES -> LessonConfidence.MEDIUM
                else -> LessonConfidence.LOW
            }
        return LessonEvidence(trades, spanDays, confidence)
    }

    fun rank(
        all: List<Lesson>,
        symbol: String,
        setup: String,
        tags: Set<String>,
        now: Long,
        limit: Int = 5,
    ): List<Lesson> =
        all
            .sortedWith(
                compareByDescending<Lesson> { score(it, symbol, setup, tags, now) }
                    .thenByDescending { it.createdAt }
                    .thenBy { it.id },
            )
            .take(limit.coerceAtLeast(0))

    private fun score(
        lesson: Lesson,
        symbol: String,
        setup: String,
        tags: Set<String>,
        now: Long,
    ): Double {
        val tagHits = lesson.tags.count { it in tags }
        val relevance =
            (if (lesson.symbol.equals(symbol, ignoreCase = true)) 2 else 0) +
                (if (lesson.setup.equals(setup, ignoreCase = true)) 2 else 0) +
                tagHits
        val ageDays = ((now.toDouble() - lesson.createdAt) / DAY_MS).coerceAtLeast(0.0)
        val decay = 0.5.pow(ageDays / HALF_LIFE_DAYS)
        val realWeight = if (lesson.kind == Kind.REAL) 1.5 else 1.0
        return relevance * decay * realWeight
    }
}
