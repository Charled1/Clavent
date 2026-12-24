package dev.clavent.chat

/**
 * What the chat screen may do with the open session (A5, ADR-0066). A session made by a removed
 * engine (Claude Code/OpenCode in proot) has no dsh log: its archived transcript stays readable,
 * but the screen is read-only — no composer, no send path ever starts an engine for it.
 */
data class ChatScreenState(
    val readOnly: Boolean,
    val showComposer: Boolean,
)

fun chatScreenState(legacy: Boolean): ChatScreenState {
    return ChatScreenState(readOnly = legacy, showComposer = !legacy)
}
