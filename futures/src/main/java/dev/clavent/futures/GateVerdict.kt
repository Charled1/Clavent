package dev.clavent.futures

import kotlinx.serialization.Serializable

/** How a gate rule acted on one trade. */
enum class GateAction { WARN, BLOCK, NONE }

/** Whether that action was right, judged after the trade closed. */
enum class GateVerdictKind { RIGHT, PARTIAL, WRONG }

/**
 * One structured gate judgement attached to a lesson: rule code (R2, L3, H5, …), how it acted on the
 * trade, and whether acting that way was right. The free-text tags (`gate-L3`, `L3-wrong-as-block`, …)
 * stay stored for compatibility; these fields are what the scorecards aggregate.
 */
@Serializable
data class GateVerdict(
    val rule: String,
    val action: GateAction,
    val verdict: GateVerdictKind,
)

object GateVerdicts {
    private val RULE_CODE = Regex("""^([A-Za-z])(\d+)([A-Za-z]?)$""")
    private val VERDICT_TAG =
        Regex(
            """^(?:gate-)?([a-z]\d+[a-z]?)""" +
                """-(partially-right|partially|partial|partly-right|correct|right|incorrect|wrong)""" +
                """(?:-(as-block|as-warn))?$""",
        )

    /** `r7A` → `R7a`; null when [code] is not a rule code. */
    fun normalizeRule(code: String): String? {
        val (letter, digits, suffix) = RULE_CODE.matchEntire(code.trim())?.destructured ?: return null
        return letter.uppercase() + digits + suffix.lowercase()
    }

    /**
     * Reads verdicts out of lesson tags: `gate-X` marks a rule that fired, `X-right|wrong|partially-right`
     * (optionally `-as-block`/`-as-warn`) judges it. An explicit `-as-` suffix wins; otherwise [hints]
     * (from the proposal's gate) supply the action, else NONE. A fired marker with no verdict records nothing.
     */
    fun parse(
        tags: List<String>,
        hints: Map<String, GateAction> = emptyMap(),
    ): List<GateVerdict> =
        tags.mapNotNull { raw ->
            val normalized = raw.trim().replace('_', '-').lowercase()
            val (code, word, suffix) =
                VERDICT_TAG.matchEntire(normalized)?.destructured ?: return@mapNotNull null
            val rule = normalizeRule(code) ?: return@mapNotNull null
            val action =
                when (suffix) {
                    "as-block" -> GateAction.BLOCK
                    "as-warn" -> GateAction.WARN
                    else -> hints[rule] ?: GateAction.NONE
                }
            GateVerdict(rule, action, verdictKind(word))
        }.distinctBy { it.rule }

    /** Explicit verdicts win per rule; tag-derived ones fill the rules the agent did not state. */
    fun merge(
        explicit: List<GateVerdict>,
        tags: List<String>,
        hints: Map<String, GateAction> = emptyMap(),
    ): List<GateVerdict> {
        val stated = explicit.associateBy { it.rule }
        return explicit + parse(tags, hints).filter { it.rule !in stated }
    }

    /** The verdicts a lesson counts with: its structured ones, or the ones parsed from its tags. */
    fun effective(lesson: Lesson): List<GateVerdict> = lesson.gateVerdicts.ifEmpty { parse(lesson.tags) }

    private fun verdictKind(word: String): GateVerdictKind =
        when (word) {
            "right", "correct" -> GateVerdictKind.RIGHT
            "wrong", "incorrect" -> GateVerdictKind.WRONG
            else -> GateVerdictKind.PARTIAL
        }
}

/** [Lesson] with verdicts backfilled from its tags; lessons that already carry structured verdicts are unchanged. */
fun Lesson.backfilledVerdicts(hints: Map<String, GateAction> = emptyMap()): Lesson =
    if (gateVerdicts.isEmpty()) copy(gateVerdicts = GateVerdicts.parse(tags, hints)) else this
