package dev.clavent.ui

import dev.clavent.mcp.untrusted
import dev.clavent.proactive.CardSource
import dev.clavent.proactive.Kinds
import dev.clavent.proactive.NotificationDraft
import dev.clavent.proactive.NotificationDraftKind
import dev.clavent.proactive.NotificationDrafts
import dev.clavent.proactive.ProactiveCard
import kotlinx.serialization.json.JsonObject
import java.time.ZoneId
import dev.clavent.proactive.R as PR

/** Stitch 46: the category of one prepared draft action, from the card kind that produced it. */
enum class DraftKind {
    MESSAGE,
    BILL,
    CALL,
    OFFER,
    BUDGET,
    FUTURES,
    TASK,
    OPEN,
}

/**
 * One draft-action row set built from a proactive card (Stitch 46). Every field is copied from the card the
 * detectors already wrote: [prompt] is the text "Open in chat" sends, [callNumber] the dialable part of a
 * `tel:` action, and [quote] the notification excerpt — for bill and campaign cards the card body IS that
 * excerpt (already nulled upstream for sensitive apps), for other kinds the body is a synthetic line and
 * is never presented as a quote.
 */
data class DraftActionView(
    val id: String,
    val title: String,
    val quote: String?,
    val kind: DraftKind,
    val prompt: String?,
    val callNumber: String?,
    /** The source notification in its `<untrusted>` wrapper (Stitch 46); null when the card carries no excerpt. */
    val sourceWrapped: String? = null,
    /** The source notification's reply key, for unread message drafts; null when it cannot be answered. */
    val replyKey: String? = null,
    /** "yyyy-MM-dd HH:mm" for a bill reminder draft (09:00 the day before the due date); null when dateless. */
    val reminderStart: String? = null,
    val createdAt: Long? = null,
    /** Display only. Never use the chat prompt as an incoming message or a suggested reply. */
    val incoming: String? = null,
) {
    fun replyFor(typed: String): String? = typed.takeIf { replyKey != null && it.isNotBlank() }

    /** How many draft rows this card carries: the prompt row plus the call-back row. */
    val actionCount: Int
        get() = listOf(prompt, callNumber).count { it != null }

    /**
     * The concrete tool call this draft executes on the user's tap (Stitch 46): a reply through `notif_reply`, or a
     * bill reminder through `calendar_add`. Null for prompt-only drafts. The caller dispatches it through phone-mcp,
     * so the PolicyEngine path still decides; nothing here sends or creates anything by itself.
     */
    fun executeCall(text: String): Pair<String, JsonObject>? {
        val draft =
            when {
                replyKey != null ->
                    NotificationDraft(NotificationDraftKind.REPLY, title, quote.orEmpty(), replyKey, null, 0L)
                reminderStart != null ->
                    NotificationDraft(
                        NotificationDraftKind.BILL_REMINDER,
                        title,
                        quote.orEmpty(),
                        null,
                        reminderStart,
                        0L,
                    )
                else -> null
            }
        return draft?.let { it.tool to it.args(text) }
    }
}

private fun draftKindOf(card: ProactiveCard): DraftKind =
    when {
        card.kind.startsWith(Kinds.TASK_PREFIX) -> DraftKind.TASK
        else ->
            when (card.kind) {
                Kinds.UNREAD -> DraftKind.MESSAGE
                Kinds.BILL -> DraftKind.BILL
                Kinds.MISSED_CALL -> DraftKind.CALL
                Kinds.CAMPAIGN -> DraftKind.OFFER
                Kinds.MONTH_SAVING -> DraftKind.BUDGET
                Kinds.REAL_BALANCE -> DraftKind.FUTURES
                else -> DraftKind.OPEN
            }
    }

/**
 * The notification-derived cards of [cards] as draft actions, in feed order. Task results are not
 * notification drafts, dismissed cards are gone, and a card with neither a prompt nor a `tel:` action
 * has nothing to act on. Notification content stays on the card it already lives on; nothing here logs it.
 */
fun draftActionsOf(
    cards: List<ProactiveCard>,
    now: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
): List<DraftActionView> =
    cards.filter { card ->
        val hasPrompt = card.prompt.isNullOrBlank().not()
        val hasCall = card.action?.startsWith("tel:") == true
        card.source == CardSource.RULE && !card.dismissed && (hasPrompt || hasCall)
    }.map { card ->
        val prompt = card.prompt?.trim()?.takeIf { it.isNotBlank() }
        val callNumber =
            card.action?.takeIf { it.startsWith("tel:") }?.removePrefix("tel:")?.trim()?.takeIf { it.isNotBlank() }
        val quote =
            if (card.kind == Kinds.BILL || card.kind == Kinds.CAMPAIGN) {
                card.body.trim().takeIf { it.isNotBlank() }
            } else {
                null
            }
        val source = card.excerpt?.trim()?.takeIf { it.isNotBlank() } ?: quote
        val replyKey =
            if (card.kind == Kinds.UNREAD) card.replyKey?.trim()?.takeIf { it.isNotBlank() } else null
        val reminderStart =
            if (card.kind == Kinds.BILL && source != null) {
                NotificationDrafts.reminderStartFor(source, now, zone)
            } else {
                null
            }
        DraftActionView(
            card.id,
            card.title,
            quote,
            draftKindOf(card),
            prompt,
            callNumber,
            source?.let { untrusted("notification", it) },
            replyKey,
            reminderStart,
            createdAt = card.createdAt,
            incoming = source,
        )
    }.filter { it.prompt != null || it.callNumber != null }

/** The small category label above a draft row (Stitch 46 strings). */
fun kindLabelRes(kind: DraftKind): Int =
    when (kind) {
        DraftKind.MESSAGE -> PR.string.draft_kind_message
        DraftKind.BILL -> PR.string.draft_kind_bill
        DraftKind.CALL -> PR.string.draft_kind_call
        DraftKind.OFFER -> PR.string.draft_kind_offer
        DraftKind.BUDGET -> PR.string.draft_kind_budget
        DraftKind.FUTURES -> PR.string.draft_kind_futures
        DraftKind.TASK -> PR.string.draft_kind_task
        DraftKind.OPEN -> PR.string.draft_kind_open
    }
