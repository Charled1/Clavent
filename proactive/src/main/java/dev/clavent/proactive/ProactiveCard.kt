package dev.clavent.proactive

import kotlinx.serialization.Serializable

/** Where a card came from: an on-device detector or a task whose result goes to the feed (spec 2026-11-28-proactive-design §5.1). */
@Serializable
enum class CardSource { RULE, TASK, CONNECTOR }

/** The gate's decision: notify (and keep in the feed), feed only, or drop it entirely. */
@Serializable
enum class Route { NOTIFY, FEED, DROP }

/** The detector kinds; a task card's kind is `task:<taskId>`. */
object Kinds {
    const val FOLLOW_UP = "follow_up"
    const val UNREAD = "unread"
    const val MISSED_CALL = "missed_call"
    const val CAMPAIGN = "campaign"
    const val BILL = "bill"
    const val MONTH_SAVING = "month_saving"
    const val REAL_BALANCE = "real_balance"

    /** The favourite team's moments (ADR-0046); written by the sports watcher, outside the daily budget. */
    const val SPORT_TEAM = "sport_team"
    const val TASK_PREFIX = "task:"

    /** A habit proposal (HabitEngine): the full kind is `habit:<pattern key>`, so muting it mutes that pattern. */
    const val HABIT_PREFIX = "habit:"
}

/** One "I noticed this" card. [title] and [body] are already localized; [body] may hold amounts and names (app only). */
@Serializable
data class ProactiveCard(
    val id: String,
    val source: CardSource,
    val kind: String,
    val title: String,
    val body: String,
    val prompt: String?,
    val createdAt: Long,
    val route: Route,
    val dismissed: Boolean = false,
    val seen: Boolean = false,
    /** Optional action URI for the card (e.g. tel: for a missed-call call-back, U4); null = none. */
    val action: String? = null,
    /** The source notification excerpt (Stitch 46 drafts): what a draft was built from; null for sensitive apps. */
    val excerpt: String? = null,
    /** The source notification's reply key (Stitch 46 reply drafts); null when it cannot be answered. */
    val replyKey: String? = null,
    val attention: Boolean = route == Route.NOTIFY,
    val deliveryReason: String? = null,
    val campaignDismissedAt: Long? = null,
    /** Closed by the user's own hand, not by housekeeping or muting. */
    val passed: Boolean = false,
)
