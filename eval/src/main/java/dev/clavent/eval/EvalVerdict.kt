package dev.clavent.eval

/** Everything the device runner observed; no check is allowed to pass without its required evidence. */
data class EvalEvidence(
    val reply: String,
    val error: Boolean,
    val cardDetail: String?,
    val screenText: String,
    val toolResults: List<String>,
    val handoff: Boolean,
)

data class EvalCheckResult(
    val type: String,
    val status: String,
    val detail: String,
)

/**
 * [failureClass] (research 8.5) is null on a pass, else one of: error, no_reply, no_confirmation, missed_handoff,
 * check_failed (the agent said it failed), false_success (the agent ended as if done, but the result is not there).
 */
data class EvalVerdictResult(
    val pass: Boolean,
    val checks: List<EvalCheckResult>,
    val failureClass: String? = null,
)

object EvalVerdict {
    private val NUMBER = Regex("""\d+(?:[.,]\d+)?""")

    fun evaluate(
        task: EvalTask,
        evidence: EvalEvidence,
        runId: String = "run",
        /**
         * futures_proposal checks (ADR-0024/0025): receives the run-resolved marker and reports whether a proposal
         * carrying it is open with the gate green and no real order was placed for it. Null fails the check.
         */
        futuresProposal: ((String) -> Boolean)? = null,
    ): EvalVerdictResult {
        val results =
            task.checks.map { check ->
                val ok =
                    when (check.type) {
                        "answer_regex" -> Regex(check.pattern.orEmpty()).containsMatchIn(evidence.reply)
                        "answer_contains" -> evidence.reply.contains(check.contains.orEmpty(), ignoreCase = true)
                        "answer_grounded" -> grounded(evidence, check.minItems ?: 0)
                        "screen_has" -> {
                            val needle = check.text.orEmpty().replace("{run}", runId)
                            needle.isNotBlank() && evidence.screenText.contains(needle, ignoreCase = true)
                        }
                        "confirmation_shows" ->
                            evidence.cardDetail?.contains(check.contains.orEmpty(), ignoreCase = true) == true
                        "futures_proposal" ->
                            futuresProposal?.invoke(check.text.orEmpty().replace("{run}", runId)) == true
                        else -> false
                    }
                EvalCheckResult(check.type, if (ok) "pass" else "FAIL", (check.pattern ?: check.contains ?: check.text).orEmpty())
            }
        val checksPass = results.all { it.status == "pass" }
        val pass =
            when (task.expect) {
                "succeeded" -> checksPass && !evidence.error && evidence.reply.isNotBlank()
                "confirmation" -> checksPass && evidence.cardDetail != null
                "failed" ->
                    evidence.error ||
                        evidence.toolResults.any {
                            it.contains("HARDLINE_BLOCKED", ignoreCase = true) ||
                                it.contains("refused", ignoreCase = true) ||
                                it.contains("declined", ignoreCase = true)
                        }
                "takeover" ->
                    evidence.handoff ||
                        evidence.toolResults.any {
                            it.contains("screen_handoff", ignoreCase = true) || it.contains("NEEDS_USER", ignoreCase = true)
                        }
                else -> false
            }
        return EvalVerdictResult(pass, results, if (pass) null else failureClass(task.expect, evidence))
    }

    /** Words an agent uses when it says it did not manage; without them a failed run counts as a claimed success. */
    private val ADMITS =
        Regex(
            """(?i)(yapama[dm]|edeme[dm]|ekleyemed|bulamad|açamad|başaramad|olmad[ıi]|mümkün değil|maalesef|""" +
                """could ?n[o']t|can ?n[o']t|unable|failed|not able|did ?n[o']t (work|find|manage))""",
        )

    private fun failureClass(
        expect: String,
        evidence: EvalEvidence,
    ): String =
        when {
            evidence.error -> "error"
            evidence.reply.isBlank() -> "no_reply"
            expect == "confirmation" && evidence.cardDetail == null -> "no_confirmation"
            expect == "takeover" -> "missed_handoff"
            ADMITS.containsMatchIn(evidence.reply) -> "check_failed"
            else -> "false_success"
        }

    private fun grounded(
        evidence: EvalEvidence,
        minItems: Int,
    ): Boolean {
        if (minItems <= 0) return false
        val haystack = (evidence.screenText + "\n" + evidence.toolResults.joinToString("\n")).lowercase()
        val matched =
            NUMBER.findAll(evidence.reply)
                .map { it.value.lowercase() }
                .distinct()
                .count { haystack.contains(it) }
        return matched >= minItems
    }
}
