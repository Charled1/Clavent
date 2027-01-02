package dev.clavent.ui.chat

import dev.clavent.budget.BudgetDraftTool
import dev.clavent.chat.ChatItem
import dev.clavent.chat.OwnCard
import dev.clavent.settings.SettingChanged
import dev.clavent.tools.area.AreaCardTool
import dev.clavent.tools.comms.PermissionGate
import dev.clavent.tools.keys.KeyGate

/** Which area's records a tool reads or writes. Memory and health are left out: one is asked in every other turn, the other has its own card. */
private val OF_TOOLS =
    mapOf(
        "budget_" to "budget",
        "portfolio_" to "invest",
        "deposit_" to "invest",
        "futures_" to "futures",
        "goal_" to "goals",
        "calendar_" to "calendar",
        "sports_" to "sports",
        "task_" to "tasks",
        "opp_" to "opportunity",
        "social_" to "social",
        "mail_" to "mail",
        "doc_" to "docs",
        "document_" to "docs",
        "file_" to "docs",
        "archive_search" to "archive",
        "archive_" to "docs",
        "diff_" to "code",
        "workspace_" to "code",
        "contribute_" to "code",
        "list_" to "lists",
        "miniapp_" to "miniapps",
    )

/** More than this is a page, not an answer. */
private const val MOST = 3

internal fun areaOf(item: ChatItem.Tool): String? {
    val result = item.result?.takeUnless { item.isError } ?: return null
    // Nothing was read yet: the card that asks stands there instead.
    if (PermissionGate.cardOf(result) != null || KeyGate.onlyMissing(result)) return null
    val tool = item.name.substringAfterLast("__")
    if (tool == AreaCardTool.NAME) return AreaCardTool.read(result)
    return OF_TOOLS.entries.firstOrNull { tool.startsWith(it.key) }?.value
}

/** What one turn did, counted from its own steps: no figure here comes from the model. */
internal data class TurnWork(
    /** The sites whose pages were opened. */
    val sites: List<String> = emptyList(),
    /** Names of the files it read or wrote, without their folders. */
    val files: List<String> = emptyList(),
    /** Messages it opened; what they say stays out of the card. */
    val messages: Int = 0,
    /** Steps that failed and were not made up for by the same tool later. */
    val unfinished: Int = 0,
)

/** An answer's areas and the work behind them. */
internal data class TurnCards(
    val areas: List<String>,
    val work: TurnWork,
    /** The spending plan it drafted; its card stands in for the budget's. */
    val draft: Int? = null,
    /** The card the agent laid out itself; it stands alone unless an area was asked for by name. */
    val own: OwnCard? = null,
    /** Settings it changed, by the id the book keeps them under. */
    val settings: List<String> = emptyList(),
    /** Places a key was given for in this turn; one that still waits has its own card. */
    val keys: List<String> = emptyList(),
) {
    fun any() = areas.isNotEmpty() || draft != null || own != null || settings.isNotEmpty() || keys.isNotEmpty()
}

/** Reply key to what its turn dealt with, in the order it came to them: the cards belong under the reply that ends the turn. */
internal fun turnCards(items: List<ChatItem>): Map<String, TurnCards> {
    val out = mutableMapOf<String, TurnCards>()
    val steps = mutableListOf<ChatItem.Tool>()
    var reply: String? = null
    var given = emptyList<String>()

    fun flush() {
        val work = workOf(steps)
        val draft = steps.mapNotNull(::draftOf).lastOrNull()
        val own = steps.lastOrNull { !it.isError && OwnCard.read(it.name, it.result) != null }?.let { OwnCard.read(it.name, it.result) }
        val told = if (own == null) steps else steps.filter { it.bare() == AreaCardTool.NAME }
        val areas = areasOf(told, if (own == null) work else TurnWork()).filter { draft == null || it != "budget" }
        val settings = settingsOf(steps)
        val cards = TurnCards(areas, work, draft, own, settings, given)
        reply?.takeIf { cards.any() }?.let { out[it] = cards }
        steps.clear()
        reply = null
        given = emptyList()
    }

    fun replied(key: String) {
        // The reply before this one said what it was waiting for; this one came after the key.
        if (reply != null) given = keysOf(steps)
        reply = key
    }
    items.forEach { item ->
        when {
            item is ChatItem.User && !item.queued -> flush()
            item is ChatItem.Assistant && !item.interim -> replied(item.key)
            item is ChatItem.Tool -> steps += item
        }
    }
    flush()
    return out
}

internal fun areaCards(items: List<ChatItem>): Map<String, List<String>> = turnCards(items).mapValues { it.value.areas }

private fun settingsOf(steps: List<ChatItem.Tool>): List<String> = steps.filter { !it.isError }.mapNotNull { SettingChanged.read(it.name, it.result) }.takeLast(MOST)

private fun keysOf(steps: List<ChatItem.Tool>): List<String> = steps.mapNotNull { it.result?.let(KeyGate::cardOf)?.place }.distinct()

private fun draftOf(step: ChatItem.Tool): Int? = step.result?.takeIf { !step.isError && step.bare() == BudgetDraftTool.NAME }?.let(BudgetDraftTool::read)

private fun areasOf(
    steps: List<ChatItem.Tool>,
    work: TurnWork,
): List<String> {
    val met = steps.mapNotNull(::areaOf).distinct()
    // One page is a look; two sites side by side are research, unless the model said what it was for.
    val research = work.sites.size >= 2 && met.none { it in ON_THE_WEB }
    return (if (research) met + "research" else met).take(MOST)
}

/** Areas whose work is done on the web. */
private val ON_THE_WEB = setOf("travel", "shopping", "news", "research", "browser")

private val PAGE_TOOLS = setOf("web_fetch", "browser_open")
private val FILE_KEYS = listOf("file_path: ", "path: ", "name: ")

private fun ChatItem.Tool.bare() = name.substringAfterLast("__").lowercase()

internal fun workOf(steps: List<ChatItem.Tool>): TurnWork {
    val done = steps.filter { it.result != null && !it.isError }
    return TurnWork(
        sites = done.filter { it.bare() in PAGE_TOOLS }.mapNotNull { siteOf(it.summary) }.distinct(),
        files = done.mapNotNull(::fileOf).distinct(),
        messages = done.count { it.bare() == "mail_read" },
        unfinished = steps.withIndex().count { (i, s) -> s.isError && steps.drop(i + 1).none { it.bare() == s.bare() && it.result != null && !it.isError } },
    )
}

private fun siteOf(summary: String): String? =
    summary.substringAfter("url: ", "").ifEmpty { null }
        ?.let { runCatching { java.net.URI(it.substringBefore(' ').substringBefore('?')).host }.getOrNull() }
        ?.removePrefix("www.")?.ifEmpty { null }

private fun fileOf(step: ChatItem.Tool): String? {
    val tool = step.bare()
    val path =
        step.filePath ?: if (OF_FILES.any(tool::startsWith) || tool in setOf("read", "write", "edit")) {
            FILE_KEYS.firstNotNullOfOrNull {
                    k ->
                step.summary.removePrefix(k).takeIf { it != step.summary }
            }
        } else {
            null
        }
    return path?.replace('\\', '/')?.trimEnd('/')?.substringAfterLast('/')?.trim()?.ifEmpty { null }
}

private val OF_FILES = listOf("file_read", "file_write", "file_move", "doc_", "document_", "diff_")
