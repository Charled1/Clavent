package dev.clavent.proactive

import dev.clavent.assistant.SuggestionRules
import dev.clavent.decision.Answer
import dev.clavent.decision.Noul
import dev.clavent.decision.NoulAnswer
import dev.clavent.decision.Question
import dev.clavent.mcp.untrusted
import dev.clavent.policy.Hardline
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Every model-facing wording of the Proactive gate in one place (spec §5.4). Text points at `summary` in the state. */
object ProactiveQuestions {
    const val URGENT = "urgent"
    const val VALUABLE = "valuable"
    const val BILL_DUE = "bill_due"
    const val AD = "ad"

    val urgent =
        Noul(
            URGENT,
            "Does the user need to see `summary` within the next few hours?",
            "It names a payment date, someone waiting for an answer, or an offer that ends soon.",
            "It is information that can wait until the user next opens the app.",
        )
    val valuable =
        Noul(
            VALUABLE,
            "Is `summary` useful information for the user personally?",
            "It is something concrete that concerns the user: a person, a bill, their money or an offer on something they use.",
            "It is a mass advertisement, a repeat, or has no real content.",
        )
    val billDue =
        Noul(
            BILL_DUE,
            "Is `summary` a bill the user has to pay by a certain date?",
            "An operator, utility or card statement asks the user to pay an amount by a due date.",
            "It advertises a product, a tariff or a discount, or confirms a payment already made.",
        )
    val ad =
        Noul(
            AD,
            "Is `summary` an advertisement or a campaign announcement?",
            "It promotes a discount, a coupon, a tariff or a sale to many people.",
            "It is a personal notice about the user's own account, bill or message.",
        )
}

/**
 * Routes a [Candidate] (spec §5.4): finance and password apps are decided by rules only; otherwise the decision model is
 * asked through [ask] (`DecisionHub.proactive`), and a missing answer falls back to rules, never to "no".
 */
class ProactiveGate(
    private val ask: suspend (String?, JsonObject, List<Question>) -> Map<String, Answer>?,
    private val label: (String?) -> String?,
    // G2/A1 seam: DecisionRules.sensitive is Hardline-only, so :proactive needs no :decision
    // screen-rules dependency for it.
    private val sensitive: (String?, String?) -> Boolean = { pkg, lbl -> Hardline.isFinancialApp(pkg, lbl) || Hardline.isPasswordManager(pkg, lbl) },
) {
    suspend fun route(
        c: Candidate,
        fromTask: Boolean = false,
    ): Verdict {
        if (sensitive(c.pkg, label(c.pkg))) return ProactiveRules.decide(c.kind, null, fromTask).copy(sensitive = true)
        val money = c.kind == Kinds.BILL || c.kind == Kinds.CAMPAIGN
        val questions =
            listOf(ProactiveQuestions.urgent, ProactiveQuestions.valuable) +
                if (money) listOf(ProactiveQuestions.billDue, ProactiveQuestions.ad) else emptyList()
        val answers = ask(c.pkg, state(c.pkg, c.kind, c.excerpt ?: c.subject.orEmpty()), questions)
        return ProactiveRules.decide(c.kind, answers?.let(::judgement), fromTask)
    }

    /**
     * A bill-looking notification from a non-bank source (SMS, Telegram, e-mail, operator apps) counts as a bill only when
     * the model says it is one and not an ad (spec §5.5). No answer: today's rule.
     */
    suspend fun isBill(
        pkg: String,
        title: String,
        text: String,
    ): Boolean {
        if (!SuggestionRules.isBill(title, text)) return false
        if (sensitive(pkg, label(pkg))) return true
        val j =
            ask(pkg, state(pkg, Kinds.BILL, "$title — $text"), listOf(ProactiveQuestions.billDue, ProactiveQuestions.ad))?.let(::judgement)
                ?: return true
        return ProactiveRules.decide(Kinds.BILL, j.copy(urgent = null, valuable = null), false).recordBill
    }

    private fun state(
        pkg: String?,
        kind: String,
        text: String,
    ): JsonObject =
        buildJsonObject {
            put("app", label(pkg) ?: pkg.orEmpty())
            put("kind", kind)
            // Shared helper (G0/S6, audit O-9): neutralizes any closing tag in the text.
            put("summary", untrusted("notification", text.take(Detectors.MAX_EXCERPT)))
        }

    private fun judgement(a: Map<String, Answer>): Judgement {
        fun p(id: String) = (a[id] as? NoulAnswer)?.p
        return Judgement(p(ProactiveQuestions.URGENT), p(ProactiveQuestions.VALUABLE), p(ProactiveQuestions.BILL_DUE), p(ProactiveQuestions.AD))
    }
}
