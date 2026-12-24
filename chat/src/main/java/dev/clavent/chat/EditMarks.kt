package dev.clavent.chat

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Tasarım 5 güven · düzenleme: "Kaydet ve yeniden gönder" opens a branch from the edited message; in that branch the
 * new message shows "Düzenlendi" and its old text on tap. One edit per branch, kept on the device with the chat.
 */
object EditMarks {
    @Serializable
    data class Edit(
        val new: String,
        val old: String,
    )

    fun apply(
        items: List<ChatItem>,
        edit: Edit?,
    ): List<ChatItem> {
        if (edit == null) return items
        val i = items.indexOfFirst { it is ChatItem.User && it.text == edit.new }
        if (i < 0) return items
        return items.toMutableList().also { it[i] = (it[i] as ChatItem.User).copy(editedFrom = edit.old) }
    }

    fun encode(e: Edit): String = Json.encodeToString(Edit.serializer(), e)

    fun decode(s: String): Edit? = runCatching { Json.decodeFromString(Edit.serializer(), s) }.getOrNull()
}
