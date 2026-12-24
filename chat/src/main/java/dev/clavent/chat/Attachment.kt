package dev.clavent.chat

/** One picked file in a chat message (G2/A1: extracted from Attachments so :engine can type against it). */
data class Attachment(
    val name: String,
    val dshPath: String,
    val image: Pair<String, String>?,
)
