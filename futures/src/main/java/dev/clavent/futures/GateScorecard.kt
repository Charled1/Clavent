package dev.clavent.futures

enum class GateScoreVerdict { GOOD, DEMOTE_SUGGESTED, NEED_DATA }

/**
 * Per rule and trade kind: how often the rule was judged right/partial/wrong as a block and as a warning.
 * [verdict] is [GateScoreVerdict.DEMOTE_SUGGESTED] only when blocks were wrong in most cases over a real
 * sample; a suggestion never changes a rule by itself; the agent acts on it with `futures_rule_propose`.
 */
data class GateScoreRow(
    val rule: String,
    val kind: Kind,
    val rightAsBlock: Int = 0,
    val partialAsBlock: Int = 0,
    val wrongAsBlock: Int = 0,
    val rightAsWarn: Int = 0,
    val partialAsWarn: Int = 0,
    val wrongAsWarn: Int = 0,
    val rightNone: Int = 0,
    val partialNone: Int = 0,
    val wrongNone: Int = 0,
) {
    val blockTotal: Int get() = rightAsBlock + partialAsBlock + wrongAsBlock
    val warnTotal: Int get() = rightAsWarn + partialAsWarn + wrongAsWarn
    val verdict: GateScoreVerdict get() = GateScorecard.verdictFor(rightAsBlock, partialAsBlock, wrongAsBlock)
}

object GateScorecard {
    /** Block verdicts needed before "mostly wrong" means anything (below it the honest answer is NEED_DATA). */
    const val MIN_BLOCK_SAMPLE = 5

    /**
     * GOOD needs a real block sample that is not mostly wrong. DEMOTE_SUGGESTED needs at least
     * [MIN_BLOCK_SAMPLE] block verdicts with a strict majority wrong. Anything else is NEED_DATA —
     * including a rule seen only as a warning, whose blocking behaviour has no evidence yet.
     */
    fun verdictFor(
        rightAsBlock: Int,
        partialAsBlock: Int,
        wrongAsBlock: Int,
    ): GateScoreVerdict {
        val total = rightAsBlock + partialAsBlock + wrongAsBlock
        if (total < MIN_BLOCK_SAMPLE) return GateScoreVerdict.NEED_DATA
        return if (wrongAsBlock * 2 > total) GateScoreVerdict.DEMOTE_SUGGESTED else GateScoreVerdict.GOOD
    }

    /** Scorecard for one trade [kind]; rules with no verdicts of that kind do not appear. */
    fun score(
        lessons: List<Lesson>,
        kind: Kind,
    ): List<GateScoreRow> = scoreKinds(lessons, setOf(kind))

    private val scoredKinds = setOf(Kind.REAL, Kind.PAPER, Kind.EXPERIMENT)

    /** Scorecard rows for every kind with verdicts, demotions first, then by block sample, then rule code. */
    fun score(lessons: List<Lesson>): List<GateScoreRow> = scoreKinds(lessons, scoredKinds)

    private class Counts {
        var rightAsBlock = 0
        var partialAsBlock = 0
        var wrongAsBlock = 0
        var rightAsWarn = 0
        var partialAsWarn = 0
        var wrongAsWarn = 0
        var rightNone = 0
        var partialNone = 0
        var wrongNone = 0

        fun add(verdict: GateVerdict) {
            when (verdict.action to verdict.verdict) {
                GateAction.BLOCK to GateVerdictKind.RIGHT -> rightAsBlock += 1
                GateAction.BLOCK to GateVerdictKind.PARTIAL -> partialAsBlock += 1
                GateAction.BLOCK to GateVerdictKind.WRONG -> wrongAsBlock += 1
                GateAction.WARN to GateVerdictKind.RIGHT -> rightAsWarn += 1
                GateAction.WARN to GateVerdictKind.PARTIAL -> partialAsWarn += 1
                GateAction.WARN to GateVerdictKind.WRONG -> wrongAsWarn += 1
                GateAction.NONE to GateVerdictKind.RIGHT -> rightNone += 1
                GateAction.NONE to GateVerdictKind.PARTIAL -> partialNone += 1
                GateAction.NONE to GateVerdictKind.WRONG -> wrongNone += 1
            }
        }
    }

    private fun scoreKinds(
        lessons: List<Lesson>,
        kinds: Set<Kind>,
    ): List<GateScoreRow> {
        val counts = mutableMapOf<Pair<Kind, String>, Counts>()
        for (lesson in lessons) {
            if (lesson.kind !in kinds) continue
            for (verdict in GateVerdicts.effective(lesson)) {
                counts.getOrPut(lesson.kind to verdict.rule) { Counts() }.add(verdict)
            }
        }
        return counts
            .map { (key, c) ->
                GateScoreRow(
                    rule = key.second,
                    kind = key.first,
                    rightAsBlock = c.rightAsBlock,
                    partialAsBlock = c.partialAsBlock,
                    wrongAsBlock = c.wrongAsBlock,
                    rightAsWarn = c.rightAsWarn,
                    partialAsWarn = c.partialAsWarn,
                    wrongAsWarn = c.wrongAsWarn,
                    rightNone = c.rightNone,
                    partialNone = c.partialNone,
                    wrongNone = c.wrongNone,
                )
            }.sortedWith(
                compareBy<GateScoreRow> { if (it.verdict == GateScoreVerdict.DEMOTE_SUGGESTED) 0 else 1 }
                    .thenByDescending { it.blockTotal }
                    .thenBy { it.rule }
                    .thenBy { it.kind.name },
            )
    }
}
