package dev.clavent.assistant

/** What a rule-based suggestion is about; the order is the display priority. */
enum class SuggestionKind { BILL, MISSED_CALL, MESSAGES, DAY_SUMMARY, MORNING, BUDGET_INCOME, BUDGET_REVIEW, FIRST_AUTOMATION }

/** A card on the empty chat. Its action only ever sends a prompt to the chat (ADR-0015). */
sealed interface Suggestion {
    val id: String

    /** From an on-device rule; text and prompt come from string resources, [subject] fills them in. */
    data class Rule(override val id: String, val kind: SuggestionKind, val subject: String?) : Suggestion

    /** From Haiku: card [text], button label [action], and the [prompt] the button sends. */
    data class Claude(override val id: String, val text: String, val action: String, val prompt: String) : Suggestion
}

/** At most this many cards show at once. */
const val MAX_SUGGESTIONS = 3

/** Rule cards first, then Claude's; duplicates and today's dismissed ones dropped; at most [MAX_SUGGESTIONS]. */
fun mergeSuggestions(
    rules: List<Suggestion.Rule>,
    claude: List<Suggestion.Claude>,
    dismissed: (String) -> Boolean,
): List<Suggestion> = (rules + claude).distinctBy { it.id }.filterNot { dismissed(it.id) }.take(MAX_SUGGESTIONS)
