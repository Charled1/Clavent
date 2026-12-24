package dev.clavent.opportunity

import dev.clavent.signal.DateText
import kotlinx.serialization.Serializable
import java.time.LocalDate

/** What kind of page a proof stands on. Two of the three askers' pages must differ in kind and in site. */
@Serializable
enum class SourceKind(val key: String) {
    FORUM("forum"),
    SHOP("shop"),
    SEARCH("search_trend"),
    NEWS("news"),
    OFFICIAL("official"),
    SOCIAL("social"),
    ;

    companion object {
        fun byKey(key: String): SourceKind? = entries.firstOrNull { it.key == key }
    }
}

/** How the people are reached: an official connection or the user's own hand. There is no other way on the list. */
@Serializable
enum class Way(val key: String) {
    THREADS("threads"),
    TELEGRAM("telegram_channel"),
    MARKET("marketplace_listing"),
    SITE("own_site"),
    HAND("by_users_hand"),
    ;

    companion object {
        fun byKey(key: String): Way? = entries.firstOrNull { it.key == key }
    }
}

/** One claim and the page it stands on. The phone saw the page open and found [quote] in it before this was written. */
@Serializable
data class Proof(
    val text: String,
    val url: String,
    val quote: String,
    val kind: SourceKind,
    @Serializable(with = DateText::class) val written: LocalDate,
)

/** A reason against. [url] when a page says so; [unknown] when the second look searched and found nothing either way. */
@Serializable
data class Against(
    val text: String,
    val url: String? = null,
    val unknown: Boolean = false,
)

@Serializable
enum class IdeaState {
    /** Found, and nobody has looked for the other side yet. Never shown as an idea. */
    FOUND,

    /** Both sides are written; the user sees it. */
    READY,

    /** The user let it go. */
    PASSED,

    /** It went into a trial. */
    TRIED,

    /** The second look found a reason that ends it, or it could not be checked. */
    DROPPED,
}

/** Why the phone itself turned an idea away; no wording of the model gets past these. */
@Serializable
enum class Barred { LICENCE, OTHERS_WORK, PLATFORM, LOGIN, MONEY, HOURS, UNCHECKED }

@Serializable
data class Idea(
    val id: String,
    val title: String,
    /** What it is, in one or two sentences. */
    val what: String,
    val askers: List<Proof>,
    val payers: List<Proof>,
    val way: Way,
    /** Hours of a two-week trial: [hands] is work only the user can do, [desk] is reading and approving. */
    val hands: Double,
    val desk: Double,
    val money: Int,
    @Serializable(with = DateText::class) val foundOn: LocalDate,
    val state: IdeaState = IdeaState.FOUND,
    val against: List<Against> = emptyList(),
    /** The second look's own opinion; it can only make the verdict harder. */
    val doubted: Boolean = false,
    @Serializable(with = DateText::class) val endedOn: LocalDate? = null,
) {
    val proofs: List<Proof> get() = askers + payers

    /** Work done by the user's own hands takes three times as long as anyone says. */
    val hours: Double get() = hands * HAND_FACTOR + desk

    /** Worth a trial only while what speaks for it still stands and outweighs what speaks against it. */
    val worth: Boolean
        get() = !doubted && IdeaRules.standing(askers) && payers.isNotEmpty() && against.count { !it.unknown } < proofs.size

    companion object {
        const val HAND_FACTOR = 3
    }
}

/** Something that did not become an idea, with its reason; it does not come back for [IdeaRules.QUIET_DAYS] days. */
@Serializable
data class Dropped(
    val title: String,
    /** In the user's language, by the model; empty when [barred] says it. */
    val why: String,
    @Serializable(with = DateText::class) val on: LocalDate,
    val barred: Barred? = null,
)
