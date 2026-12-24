package dev.clavent.assistant

import dev.clavent.tools.notify.NotificationEntry
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

/** Everything the rules look at; gathered by [SuggestionEngine], plain data so the rules are testable. */
data class RuleInputs(
    val now: LocalDateTime,
    val notifications: List<NotificationEntry>,
    val hasTodayNotes: Boolean,
    val digestDoneToday: Boolean,
    val automationCount: Int,
    val messagingPackages: Set<String>,
    val dialerPackages: Set<String>,
    val zone: ZoneId = ZoneId.systemDefault(),
    /** Bill notifications from finance apps (app, time), kept without content by [BankBills]. */
    val bankBills: List<Pair<String, Long>> = emptyList(),
    /** What the budget notes say (ADR-0018); null when they could not be read. */
    val budget: BudgetSignal? = null,
)

/** Just enough of the budget for the month-start and income cards. */
data class BudgetSignal(val lastMonthExists: Boolean, val incomeKnown: Boolean, val entriesThisMonth: Int)

/** On-device suggestion rules (ADR-0015): no network, no Claude. */
object SuggestionRules {
    val MESSAGING_PACKAGES = setOf("com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "com.google.android.apps.messaging")
    val DIALER_PACKAGES = setOf("com.google.android.dialer", "com.android.incallui", "com.miui.voip", "com.android.phone")

    /** A bare "ödeme" is not here: "Ödeme fırsatı" campaigns matched it (İş 6, spec 2026-11-28-proactive-design §5.5). */
    private val BILL_WORDS = listOf("fatura", "son odeme", "bill", "payment due")

    /** Campaign wording; a bill notice using it only counts when it also names a due date. */
    private val CAMPAIGN = Regex("""kampanya|indirim|firsat|kupon|hediye|promo|\bsale\b|%\s?\d+|\d+\s?%""")

    /** A due word followed closely by a number: "son ödeme tarihi 05.12", "son ödeme 30.11", "due date: 12/5". */
    private val DUE_DATE = Regex("""(son odeme|son gun|payment due|due date)\D{0,25}\d""")

    /** A payment that already happened (confirmation, card spend, refund) is not a bill to pay. */
    private val PAID_WORDS =
        listOf(
            "odemeniz alindi", "odeme alindi", "odendi", "gerceklesti", "basariyla", "alinmistir", "tahsil edildi",
            "harcama", "satin alma", "iade",
            "payment received", "thank you for your payment", "payment successful", "purchase", "refund",
        )

    /** A due date wins over the paid words: a card statement says "harcamalarınız … son ödeme tarihi". */
    private val DUE_WORDS = listOf("son odeme", "son gun", "payment due", "due date")
    private val MISSED_WORDS = listOf("cevapsiz", "missed")
    private const val MESSAGES_MIN = 3
    private const val MESSAGES_HOURS = 6L
    private const val MAX_SUBJECT = 200

    /** Bills and missed calls older than this are not worth a card any more. */
    private const val RECENT_HOURS = 24L

    const val BANK_PREFIX = "bankbill:"

    /** The app of a bill card (live "bill:" or content-free "bankbill:"); null for other cards. */
    fun billPackageOf(id: String): String? =
        listOf(
            BANK_PREFIX,
            "bill:",
        ).firstOrNull { id.startsWith(it) }?.let { id.removePrefix(it).substringBeforeLast(":").ifEmpty { null } }

    /** A bill to pay (not a payment that already happened); a due date wins over the paid words. */
    fun isBill(
        title: String,
        text: String,
    ): Boolean =
        fold("$title $text").let { t ->
            BILL_WORDS.any { it in t } && (DUE_WORDS.any { it in t } || PAID_WORDS.none { it in t }) &&
                (!CAMPAIGN.containsMatchIn(t) || hasDueDate(t))
        }

    /** Campaign or offer wording (sale, coupon, discount, a percentage). */
    fun isCampaign(
        title: String,
        text: String,
    ): Boolean = CAMPAIGN.containsMatchIn(fold("$title $text"))

    /** [folded] text names a due date (see [DUE_DATE]). */
    fun hasDueDate(folded: String): Boolean = DUE_DATE.containsMatchIn(folded)

    fun evaluate(i: RuleInputs): List<Suggestion.Rule> {
        val out = mutableListOf<Suggestion.Rule>()
        val date = i.now.toLocalDate()

        fun since(hours: Long) = i.now.minusHours(hours).atZone(i.zone).toInstant().toEpochMilli()
        val recent = i.notifications.filter { it.postTime >= since(RECENT_HOURS) }

        // One card per app and day: the newest bill notification, with its text (amount and due date are there).
        recent.filter { isBill(it.title, it.text) }
            .sortedByDescending { it.postTime }.distinctBy { it.packageName }
            .forEach { out += Suggestion.Rule("bill:${it.packageName}:$date", SuggestionKind.BILL, subject(it)) }
        // After a restart a finance app's bill has only its app left: the card names the app, nothing else.
        val billApps = out.map { it.id.substringAfter("bill:").substringBefore(":") }.toSet()
        i.bankBills.filter { (pkg, at) -> at >= since(RECENT_HOURS) && pkg !in billApps }
            .forEach { (pkg, _) -> out += Suggestion.Rule("$BANK_PREFIX$pkg:$date", SuggestionKind.BILL, pkg) }

        recent.filter { it.packageName in i.dialerPackages && fold(it.title + " " + it.text).let { t -> MISSED_WORDS.any { w -> w in t } } }
            .sortedByDescending { it.postTime }.distinctBy { it.text.ifBlank { it.title } }
            .forEach {
                out +=
                    Suggestion.Rule(
                        "missed:${it.text.ifBlank { it.title }.hashCode()}:$date",
                        SuggestionKind.MISSED_CALL,
                        subject(it),
                    )
            }

        i.notifications.filter { it.packageName in i.messagingPackages && it.postTime >= since(MESSAGES_HOURS) }
            .groupBy { it.packageName }
            .filterValues { it.size >= MESSAGES_MIN }
            .keys.sorted()
            .forEach { out += Suggestion.Rule("messages:$it:$date", SuggestionKind.MESSAGES, it) }

        val hour = i.now.hour
        if (hour in 20..22 && i.hasTodayNotes && !i.digestDoneToday) out += Suggestion.Rule("day:$date", SuggestionKind.DAY_SUMMARY, null)
        if (hour in 6..9) out += Suggestion.Rule("morning:$date", SuggestionKind.MORNING, null)
        i.budget?.let { b ->
            val month = java.time.YearMonth.from(date)
            if (date.dayOfMonth <= 3 && b.lastMonthExists) {
                val last = month.minusMonths(1)
                val name =
                    last.month.getDisplayName(java.time.format.TextStyle.FULL_STANDALONE, Locale.getDefault())
                        .replaceFirstChar { it.titlecase(Locale.getDefault()) }
                out += Suggestion.Rule("budget-review:$last", SuggestionKind.BUDGET_REVIEW, name)
            }
            if (!b.incomeKnown && b.entriesThisMonth >= 1) {
                out += Suggestion.Rule("budget-income:$month", SuggestionKind.BUDGET_INCOME, null)
            }
        }
        if (i.automationCount == 0) out += Suggestion.Rule("automation:first", SuggestionKind.FIRST_AUTOMATION, null)

        return out.distinctBy { it.id }.sortedBy { it.kind.ordinal }
    }

    private fun subject(n: NotificationEntry): String =
        listOf(n.title, n.text).filter { it.isNotBlank() }.joinToString(" — ").take(MAX_SUBJECT)

    /** Lower case without Turkish diacritics, so "Son Ödeme" matches "son odeme". */
    // Public since the :budget extraction (G2/A1): budget/chat/proactive callers in :app fold names too.
fun fold(s: String): String =
        s.lowercase(Locale.ROOT)
            .replace('ç', 'c').replace('ğ', 'g').replace('ı', 'i').replace("i̇", "i")
            .replace('ö', 'o').replace('ş', 's').replace('ü', 'u')
}
