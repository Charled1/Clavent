package dev.clavent.quick

/**
 * Whether the quick sheet opens a new chat (OpenCode audit P0.1): a prompt from another screen (Vadeli, Budget) is its
 * own topic, so it does not land in the open chat when that one has content. The bubble, the tile and selected text
 * keep the open chat. A sheet recreated after rotation has already decided.
 */
fun opensFreshChat(
    prompt: String?,
    chatHasItems: Boolean,
    restored: Boolean,
): Boolean = !restored && !prompt.isNullOrBlank() && chatHasItems
