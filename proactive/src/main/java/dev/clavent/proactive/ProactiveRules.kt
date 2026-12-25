package dev.clavent.proactive

/** The decision model's judgments on one candidate; null fields were not asked or not answered. */
data class Judgement(
    val urgent: Double?,
    val valuable: Double?,
    val billDue: Double?,
    val ad: Double?,
)

/** Where a candidate goes, under which kind (a bill may turn out to be a campaign), and whether it is a bill to record. */
data class Verdict(
    val route: Route,
    val kind: String,
    val recordBill: Boolean,
    /** A finance or password app: decided by rules, and the card keeps no notification content (spec §5.4 step 2). */
    val sensitive: Boolean = false,
)

/** Spec 2026-11-28-proactive-design §5.4 truth table: the model judges, this code decides. */
object ProactiveRules {
    const val YES = 0.7
    const val NO = 0.3

    /** Without the model (off, no answer, or a sensitive source). */
    fun byRules(
        kind: String,
        fromTask: Boolean,
    ): Route =
        when {
            fromTask -> Route.FEED
            kind == Kinds.MISSED_CALL || kind == Kinds.BILL -> Route.NOTIFY
            // Without the model a campaign's worth is unknown: when in doubt, don't show it.
            kind == Kinds.CAMPAIGN -> Route.DROP
            else -> Route.FEED
        }

    fun decide(
        kind: String,
        j: Judgement?,
        fromTask: Boolean,
    ): Verdict {
        if (j == null) {
            return Verdict(byRules(kind, fromTask), kind, recordBill = kind == Kinds.BILL && !fromTask)
        }

        fun yes(p: Double?) = p != null && p >= YES

        fun no(p: Double?) = p != null && p <= NO
        if (kind == Kinds.BILL) {
            if (yes(j.billDue) && j.ad != null && j.ad < NO) return Verdict(if (yes(j.urgent)) Route.NOTIFY else Route.FEED, kind, true)
            return if (yes(j.ad)) decide(Kinds.CAMPAIGN, j, fromTask) else Verdict(Route.DROP, kind, false)
        }
        if (no(j.valuable)) return Verdict(Route.DROP, kind, false)
        if (kind == Kinds.CAMPAIGN) {
            val route =
                if (!yes(j.valuable)) {
                    Route.DROP
                } else if (yes(j.urgent)) {
                    Route.NOTIFY
                } else {
                    Route.FEED
                }
            return Verdict(route, kind, false)
        }
        return Verdict(if (yes(j.urgent)) Route.NOTIFY else Route.FEED, kind, false)
    }
}
