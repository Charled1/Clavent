package dev.clavent.chat

/**
 * What a user message's menu offers for branching (D.13). [edit]: "Edit" opens a branch (otherwise the old in-place
 * edit). [retry]: "Retry" on the last message. [enabled]: false while a turn runs (the engine refuses a running fork).
 */
data class BranchActions(
    val edit: Boolean,
    val retry: Boolean,
    val enabled: Boolean,
)

fun branchActions(
    item: ChatItem.User,
    isLastUser: Boolean,
    busy: Boolean,
    dsh: Boolean,
): BranchActions {
    val edit = dsh && canBranch(item)
    return BranchActions(edit = edit, retry = edit && isLastUser, enabled = !busy)
}

/** The branch's name in the drawer: the source's name, else its first question, in the "(branch)" format. */
fun branchTitle(
    source: String?,
    fallback: String,
    format: (String) -> String,
): String = format(source?.takeIf { it.isNotBlank() } ?: fallback)

/**
 * The message an edit branches from, only while the chat it was started in is open: after switching chats the
 * message id means nothing to the new chat, so sending is an ordinary turn there.
 */
fun editTarget(
    editing: String?,
    editingSession: String?,
    openSession: String?,
): String? = editing?.takeIf { editingSession != null && editingSession == openSession }

/** A failed edit/retry gives [typed] back to the composer: into an empty box, or below what was typed since. */
fun restoredDraft(
    current: String,
    typed: String,
): String =
    when {
        typed.isBlank() -> current
        current.isBlank() -> typed
        else -> current + "\n\n" + typed
    }
