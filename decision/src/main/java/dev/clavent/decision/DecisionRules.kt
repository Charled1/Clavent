package dev.clavent.decision

import dev.clavent.policy.Hardline
import dev.clavent.tools.screen.UiNode

data class ScreenFlags(
    val loading: Boolean,
    val overlay: Boolean,
    val login: Boolean,
    val error: Boolean,
)

data class ScreenVerdict(
    val hidden: Set<Int>,
    val flags: ScreenFlags?,
)

/** Truth tables of spec 2026-11-27-decision-model-design §5.2: the model judges, this code decides. */
object DecisionRules {
    const val FILTER_MIN_NODES = 40
    const val MAX_FILTER_QUESTIONS = 120
    const val MAX_TAP_CANDIDATES = 30
    const val MAX_ROUTE_CANDIDATES = 30
    private const val HIDE_AT_OR_BELOW = 0.3
    private const val YES = 0.7
    private const val TOP_OPTION = 0.6
    private const val CHAT_AT_OR_BELOW = 0.15
    private val DIALOG_BUTTON = Regex("android:id/button[123]$")

    fun protectedNode(n: UiNode): Boolean {
        val viewId = n.viewId
        return n.focused || n.editable || (viewId != null && DIALOG_BUTTON.containsMatchIn(viewId))
    }

    fun hidden(
        nodes: List<UiNode>,
        relevance: Map<Int, Double>,
    ): Set<Int> =
        relevance
            .filter { (i, p) -> p <= HIDE_AT_OR_BELOW && i in nodes.indices && !protectedNode(nodes[i]) }
            .keys

    fun codeSaysLoading(nodes: List<UiNode>): Boolean = nodes.any { it.className.contains("ProgressBar") }

    fun flags(a: Map<String, Answer>): ScreenFlags {
        fun yes(id: String) = ((a[id] as? NoulAnswer)?.p ?: 0.0) >= YES
        return ScreenFlags(
            loading = yes(DecisionQuestions.LOADING),
            overlay = yes(DecisionQuestions.OVERLAY),
            login = yes(DecisionQuestions.LOGIN),
            error = yes(DecisionQuestions.ERROR),
        )
    }

    fun pickTarget(
        anyMatch: Double?,
        choice: Map<String, Double>?,
    ): String? {
        if (anyMatch == null || anyMatch < YES || choice.isNullOrEmpty()) return null
        val top = choice.maxBy { it.value }
        return top.key.takeIf { top.value >= TOP_OPTION }
    }

    /** Same thresholds as [pickTarget]: a route is replayed only when the model is sure. */
    fun pickRoute(
        anyMatch: Double?,
        choice: Map<String, Double>?,
    ): String? = pickTarget(anyMatch, choice)

    /**
     * Plain conversation only when the model is sure (at or below [CHAT_AT_OR_BELOW]) and the code rule agrees:
     * never chat-only for a message naming the user's own data or a phone job ([JOB_WORDS]), nor for a reply to a
     * previous assistant message that ended with a question (a follow-up lands there). The model may still be
     * wrong either way; the chat-only prompt's marker escape is the last net.
     */
    fun chatOnly(
        pAction: Double?,
        message: String? = null,
        previousReply: String? = null,
    ): Boolean {
        val sure = pAction != null && pAction <= CHAT_AT_OR_BELOW
        val namesJob = JOB_WORDS.any { it in message?.lowercase().orEmpty() }
        val previousAsked = previousReply?.trimEnd()?.endsWith("?") == true
        return sure && !namesJob && !previousAsked
    }

    /**
     * Own-data and phone-job words (tr + en), lower-case stems matched as substrings: deliberately conservative —
     * a false hit only keeps the tools on, a miss strips them. Small talk ("teşekkürler", "thanks", "naber") hits
     * none of these.
     */
    private val JOB_WORDS =
        listOf(
            // Turkish: budget, calendar, step count, reminder/memory, summary, research/web, mini app, SMS, send.
            "bütçe", "takvim", "adım say", "hatırla", "özet", "araştır", "web", "mini uyg", "sms", "gönder",
            // English: budget, calendar, steps, remind, summary, research, mini app, SMS, web, send me.
            "budget", "calendar", "steps", "remind", "summary", "research", "mini app", "sms", "web", "send me",
        )

    /**
     * The last turn used a tool, so the next message is likely a short reply in a running phone task ("devam et",
     * "tamam"): it must keep the phone tools even when it reads as conversation (A2).
     */
    fun midTask(items: List<dev.clavent.chat.ChatItem>): Boolean {
        val lastUser = items.indexOfLast { it is dev.clavent.chat.ChatItem.User }
        return lastUser >= 0 && items.drop(lastUser + 1).any { it is dev.clavent.chat.ChatItem.Tool }
    }

    fun sensitive(
        pkg: String?,
        label: String?,
    ): Boolean = Hardline.isFinancialApp(pkg, label) || Hardline.isPasswordManager(pkg, label)
}
