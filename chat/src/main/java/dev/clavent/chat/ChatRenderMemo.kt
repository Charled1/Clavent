package dev.clavent.chat

private const val JOB_TITLE_LIMIT = 60

/**
 * Everything the chat screen derives from the visible item list in one pass: tool groups, the reply
 * source chips, each job card's title and the last user/assistant keys.
 *
 * A plain class (identity equality) on purpose: Compose `remember` keys and strong-skipping compare
 * these by reference, so a memoized instance is an O(1) hit. [ChatItem] deliberately carries no
 * `@Immutable`: its models hold collections and (mime, base64) image pairs whose structural `equals`
 * would dwarf the recomposition it saved; the list identity memo below is the cheap gate.
 */
class ChatRenderDerivations(
    val groups: List<List<ChatItem>>,
    val replySources: Map<String, List<Source>>,
    val jobTitles: Map<String, String>,
    val lastUserKey: String?,
    val lastAssistantKey: String?,
)

/**
 * Single-entry memo keyed by list identity (`===`): the chat state flow emits a fresh list on every
 * streamed piece, but the structural derivations only change when the list instance does. Same
 * instance in, same derivations instance out — no grouping, chip or title work repeated per frame.
 */
class ChatRenderMemo {
    private var lastItems: List<ChatItem>? = null
    private var lastResult: ChatRenderDerivations? = null

    @Synchronized
    fun get(
        items: List<ChatItem>,
        compute: (List<ChatItem>) -> ChatRenderDerivations,
    ): ChatRenderDerivations {
        val cached = lastResult
        if (items === lastItems && cached != null) return cached
        val computed = compute(items)
        lastItems = items
        lastResult = computed
        return computed
    }
}

/** The one-pass structural derivation the chat screen needs; [groupTools] is the caller's grouping. */
fun chatDerivations(
    items: List<ChatItem>,
    groupTools: (List<ChatItem>) -> List<List<ChatItem>>,
): ChatRenderDerivations {
    val groups = groupTools(items)
    return ChatRenderDerivations(
        groups = groups,
        replySources = SourceChips.byReply(items),
        jobTitles =
            jobTitlesOf(groups) { text ->
                displayPrompt(text).lineSequence().firstOrNull().orEmpty().take(JOB_TITLE_LIMIT)
            },
        lastUserKey = items.lastOrNull { it is ChatItem.User }?.key,
        lastAssistantKey = (items.lastOrNull() as? ChatItem.Assistant)?.key,
    )
}

/** Each job card is titled with the request it serves: the user message before its group. */
fun jobTitlesOf(
    groups: List<List<ChatItem>>,
    firstLine: (String) -> String,
): Map<String, String> {
    var lastUser = ""
    return buildMap {
        groups.forEach { group ->
            val first = group.first()
            if (first is ChatItem.User) lastUser = firstLine(first.text)
            if (group.size > 1 || first is ChatItem.Tool) put(first.key, lastUser)
        }
    }
}

/** Lazy item reuse slot for one chat row/group; runs of tool steps share the card slot. */
fun chatContentType(group: List<ChatItem>): String =
    when {
        group.isEmpty() -> "empty"
        group.size > 1 -> "tools"
        else ->
            when (group[0]) {
                is ChatItem.User -> "user"
                is ChatItem.Assistant -> "assistant"
                is ChatItem.Tool -> "tool"
                is ChatItem.Notice -> "notice"
                is ChatItem.Reasoning -> "reasoning"
                is ChatItem.Job -> "job"
                is ChatItem.TaskSummary -> "task"
            }
    }

/**
 * The LazyColumn index auto-scroll should land on, or -1 for none. Keyed on structure (group count)
 * rather than items, so a streamed text piece on the last reply never re-triggers a scroll.
 */
fun autoScrollTarget(
    groupCount: Int,
    thinking: Boolean,
): Int = if (thinking) groupCount else groupCount - 1
