package dev.clavent.chat

/** Text handed from another screen to the composer; the user chooses replace or append. */
class ChatDraft {
    private var pending: String? = null

    @Synchronized
    fun offer(text: String) {
        pending = text
    }

    @Synchronized
    fun take(): String? = pending.also { pending = null }
}
