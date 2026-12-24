package dev.clavent.policy

/**
 * Why an approval was refused (A9, 2026-12-04). Only [USER_DENIED] means the user tapped deny; the others say what
 * actually happened, so the model never reports "the user declined" when no card was answered or even shown.
 * [code] goes to the engine (approval/request `reason`); [message] is what a phone tool's refusal tells the model.
 */
enum class Refusal(val code: String) {
    USER_DENIED("user_denied"),
    NOT_ANSWERED("approval_timeout"),
    UNSEEN("approval_unavailable"),
    TURN_ENDED("turn_ended"),
    TASK_ALLOW_LIST("task_allow_list"),
    HARDLINE("hardline"),
    ERROR("approval_error"),
    OWNER_UNVERIFIED("owner_unverified"),
    GRANT_REVOKED("grant_revoked"),
    OWN_CALL("needs_own_call"),
    OWN_TOOL("own_tool_limit"),
    ;

    fun message(tool: String): String =
        when (this) {
            USER_DENIED -> "The user declined '$tool' on the phone. Do not retry it; ask what they want instead."
            NOT_ANSWERED ->
                "The approval card for '$tool' was on the phone but nobody answered within 60 seconds; the user may not be looking. " +
                    "Do not retry on your own: tell the user it needs their approval on the phone."
            UNSEEN ->
                "The approval card for '$tool' could not be shown: Clavent's notifications (approval channel) are off and Clavent was not " +
                    "on screen, so nobody saw it. Ask the user to allow Clavent notifications, then try again when they say so."
            TURN_ENDED -> "The approval for '$tool' was withdrawn because the user stopped this turn or sent a new message. Do not retry it."
            TASK_ALLOW_LIST -> "'$tool' is not on this task's allowed tools, so it was refused without asking. Finish without it and say it was needed."
            HARDLINE -> "This '$tool' call was refused by Clavent's fixed safety rules (scope: this call only; the tool still works). Do not seek the same effect another way."
            OWNER_UNVERIFIED ->
                "The phone is locked and whoever asked has not confirmed with the owner's fingerprint, so '$tool' did not run. " +
                    "Answer only general questions; tell them to confirm on the phone for anything personal."
            ERROR -> "Clavent's approval check for '$tool' failed (an internal error, not the user's choice). Tell the user; they can retry."
            OWN_CALL -> "'$tool' needs the user's approval, so it cannot run inside a series. Call it on its own; that shows the card."
            OWN_TOOL -> "'$tool' did not run: a tool you wrote may only do what its approved list names, and never anything that needs a card."
            GRANT_REVOKED ->
                "The scoped permission for '$tool' was revoked while its approval card was open, so it did not run. " +
                    "Do not retry it on your own."
        }
}

/** An approval's outcome: [allowed], or the [refusal] that explains why not. */
data class ApprovalAnswer(
    val allowed: Boolean,
    val refusal: Refusal?,
    /** For a hardline refusal: which rule and word matched, sent to the engine so the model can tell (report 2026-12-05). */
    val detail: String? = null,
) {
    companion object {
        val ALLOWED = ApprovalAnswer(true, null)

        fun refused(refusal: Refusal) = ApprovalAnswer(false, refusal)

        /** For approvers that only know yes or no: a no was the user's. */
        fun of(allowed: Boolean) = if (allowed) ALLOWED else refused(Refusal.USER_DENIED)
    }
}
