package dev.clavent.checklist

/** A reply handed from chat to the checklist screen for review before saving. */
class ChecklistDraft {
    private var pending: String? = null

    @Synchronized
    fun offer(content: String) {
        pending = content
    }

    @Synchronized
    fun take(): String? = pending.also { pending = null }
}
