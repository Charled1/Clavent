package dev.clavent.chat

import androidx.annotation.StringRes
import dev.clavent.chat.R

/** Where a reply's facts came from, as the user would name it (Tasarım 5 güven · kaynak satırı). */
enum class Source(
    @StringRes val label: Int,
) {
    WEB(R.string.source_web),
    SCREEN(R.string.source_screen),
    NOTIFICATIONS(R.string.source_notifications),
    MESSAGES(R.string.source_messages),
    CONTACTS(R.string.source_contacts),
    CALENDAR(R.string.source_calendar),
    FILES(R.string.source_files),
    MEMORY(R.string.source_memory),
    FUTURES(R.string.source_futures),
    BUDGET(R.string.source_budget),
    HEALTH(R.string.source_health),
}

/**
 * Kaynak satırı: only replies that used tools get one, under the reply that ends the turn; tapping it opens the trace.
 * Tools that read nothing the user would call a source (tasks, settings…) add no chip.
 */
object SourceChips {
    private val PREFIXES =
        listOf(
            "web_" to Source.WEB,
            "browser_" to Source.WEB,
            "screen_" to Source.SCREEN,
            "image_ocr" to Source.SCREEN,
            "notif_" to Source.NOTIFICATIONS,
            "sms_" to Source.MESSAGES,
            "mail_" to Source.MESSAGES,
            "call_log" to Source.MESSAGES,
            "contact_" to Source.CONTACTS,
            "calendar_" to Source.CALENDAR,
            "file_" to Source.FILES,
            "memory_" to Source.MEMORY,
            "saved_search" to Source.MEMORY,
            "futures_" to Source.FUTURES,
            "market_data" to Source.FUTURES,
            "budget_" to Source.BUDGET,
            "health_" to Source.HEALTH,
        )

    /** [name] may carry an MCP server prefix ("mcp__phone__screen_read"); only the tool's own name counts. */
    fun sourceOf(name: String): Source? {
        val bare = name.substringAfterLast("__")
        return PREFIXES.firstOrNull { (p, _) -> bare.startsWith(p) }?.second
    }

    /** Reply key → its turn's sources, in first-use order. A reply followed by more tool steps does not end the turn. */
    fun byReply(items: List<ChatItem>): Map<String, List<Source>> {
        val out = mutableMapOf<String, List<Source>>()
        val sources = LinkedHashSet<Source>()
        var ending: String? = null

        fun flush() {
            val key = ending
            if (key != null && sources.isNotEmpty()) out[key] = sources.toList()
            sources.clear()
            ending = null
        }
        items.forEach { item ->
            when (item) {
                is ChatItem.User -> flush()
                is ChatItem.Tool -> {
                    sourceOf(item.name)?.let(sources::add)
                    ending = null
                }
                is ChatItem.Assistant -> ending = item.key
                else -> Unit
            }
        }
        flush()
        return out
    }
}
