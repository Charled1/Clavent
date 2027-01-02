package dev.clavent.ui

/** What kind of risk an approval carries; decides its colour, header and the line about its effect. Display only. */
enum class ApprovalKind { MESSAGE, LOCK, MONEY, SYSTEM, SCREEN, OTHER }

/** Design plan Faz 3: one look for every approval. The decision itself stays with PolicyEngine / ApprovalCenter. */
object ApprovalLook {
    fun kind(tool: String): ApprovalKind {
        val t = tool.substringAfterLast("__").lowercase()
        return when {
            listOf("futures", "order", "trade", "transfer").any { it in t } -> ApprovalKind.MONEY
            listOf("unlock", "password", "pin").any { it in t } -> ApprovalKind.LOCK
            listOf("reply", "send", "sms", "message", "mail", "call").any { it in t } -> ApprovalKind.MESSAGE
            "shell" in t -> ApprovalKind.SYSTEM
            t.startsWith("screen_") || t.startsWith("app_") -> ApprovalKind.SCREEN
            else -> ApprovalKind.OTHER
        }
    }

    /** Tasarım turu 5: money and lock are confirmed with a fingerprint (or the phone's PIN), never a bare tap. */
    fun needsBiometric(kind: ApprovalKind): Boolean = kind == ApprovalKind.MONEY || kind == ApprovalKind.LOCK

    /**
     * The card of this tool may wait for hours (ADR-0152). A tap on the screen, an unlock and a price are true only now, and the
     * screen tools hold the phone for everyone while they ask: those keep their minute.
     */
    fun keeps(tool: String): Boolean = kind(tool) !in setOf(ApprovalKind.SCREEN, ApprovalKind.MONEY, ApprovalKind.LOCK) && !tool.substringAfterLast("__").startsWith("screen_")

    /** Tasarım turu 5: only message and screen approvals can be quieted for ten minutes. */
    fun quietable(kind: ApprovalKind): Boolean = kind == ApprovalKind.MESSAGE || kind == ApprovalKind.SCREEN

    /** JSON-looking detail keeps a monospace block; a sentence reads as text. */
    fun looksLikeData(detail: String): Boolean = detail.trimStart().let { it.startsWith("{") || it.startsWith("[") }

    /** Kinds whose card carries a line about what the action does (the effect texts in ChatScreen). */
    fun hasEffectLine(kind: ApprovalKind): Boolean {
        return kind == ApprovalKind.MESSAGE || kind == ApprovalKind.LOCK || kind == ApprovalKind.MONEY
    }
}
