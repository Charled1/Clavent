package dev.clavent.tools.screen

/**
 * Decides what a `screen_type` submit does after the text lands. The WhatsApp message field is
 * multiline, so the keyboard Enter action only inserts a newline there and never sends: a
 * WhatsApp submit must click the visible Send button instead, and fail when there is none —
 * Enter is never a fallback. Search fields (and every other app) keep the IME Enter submit.
 * Pure node matching over [UiNode], so it runs in unit tests without Android types.
 */
object WhatsAppSendButton {
    const val PACKAGE = "com.whatsapp"

    /** WhatsApp Business shares the same conversation UI (and multiline field), under its own package. */
    const val BUSINESS_PACKAGE = "com.whatsapp.w4b"

    const val SEND_VIEW_ID = "com.whatsapp:id/send"

    private val SEND_VIEW_IDS = setOf(SEND_VIEW_ID, "com.whatsapp.w4b:id/send")

    private val SEND_DESCRIPTIONS = setOf("send", "gönder")

    sealed interface SubmitPlan {
        /** Click the Send button at this index of the read-after-typing nodes. */
        data class TapSend(val index: Int) : SubmitPlan

        /** Nothing was sent; not even Enter was pressed. */
        data object FailNoSendButton : SubmitPlan

        /** Press the keyboard Enter/Send action on the field, as before. */
        data object PressEnter : SubmitPlan
    }

    fun isWhatsApp(packageName: String?): Boolean = packageName == PACKAGE || packageName == BUSINESS_PACKAGE

    /**
     * The submit plan for [nodesAfterTyping]: in WhatsApp (outside a search field) the enabled
     * Send button, by exact view id first and then by a Send/Gönder content description;
     * [SubmitPlan.FailNoSendButton] when neither is there. Everywhere else, IME Enter.
     */
    fun plan(
        packageName: String?,
        searchField: Boolean,
        nodesAfterTyping: List<UiNode>,
    ): SubmitPlan {
        if (!isWhatsApp(packageName) || searchField) return SubmitPlan.PressEnter
        val byId = nodesAfterTyping.indexOfFirst { it.enabled && it.viewId in SEND_VIEW_IDS }
        val byDesc =
            nodesAfterTyping.indexOfFirst { node ->
                node.enabled && isSendDescription(node.desc)
            }
        return when {
            byId >= 0 -> SubmitPlan.TapSend(byId)
            byDesc >= 0 -> SubmitPlan.TapSend(byDesc)
            else -> SubmitPlan.FailNoSendButton
        }
    }

    private fun isSendDescription(desc: String?): Boolean {
        val text = desc?.trim().orEmpty()
        return SEND_DESCRIPTIONS.any { it.equals(text, ignoreCase = true) }
    }
}
