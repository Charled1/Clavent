package dev.clavent.social

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What happens with one post now. */
sealed interface PostStep {
    /** Who posts on this account? Asked once. */
    data object Ask : PostStep

    /** Lay it ready for the user's own tap. */
    data object Lay : PostStep

    data class Wait(val until: Long) : PostStep

    /** Tell the user; it goes out at [at] unless stopped. */
    data class Tell(val at: Long) : PostStep

    data object Send : PostStep
}

/** The rules of posting as arithmetic: no clock, no network, no screen. */
object PostPlan {
    const val TELL_MS = 10 * 60_000L

    /** [connected]: the account is signed in here. [held]: "Hepsini durdur" is on. */
    fun step(
        post: Post,
        rules: PostRules,
        now: Long,
        sent: List<Long>,
        connected: Boolean,
        held: Boolean,
        zone: ZoneId,
    ): PostStep? {
        if (!post.open) return null
        if (post.network.agent && rules.poster == null) return PostStep.Ask
        val slot = slot(maxOf(post.at, now), rules, sent, zone)
        // The user's own tap has no daily limit and no hours: only its wished time counts.
        if (!post.network.agent || rules.poster == Poster.ME || !connected) return if (now >= post.at) PostStep.Lay else PostStep.Wait(post.at)
        if (held) return null
        if (!rules.tell) return if (slot <= now) PostStep.Send else PostStep.Wait(slot)
        val told = post.told
        if (post.state == PostState.TOLD && told != null) {
            val due = slot(maxOf(post.at, told + TELL_MS), rules, sent, zone)
            return if (due <= now) PostStep.Send else PostStep.Wait(due)
        }
        // Told ten minutes ahead; a post already due is told now and goes ten minutes later.
        return if (now >= slot - TELL_MS) PostStep.Tell(slot(maxOf(post.at, now + TELL_MS), rules, sent, zone)) else PostStep.Wait(slot - TELL_MS)
    }

    /** The first moment from [from] on that is inside the hours of a day with room left. */
    fun slot(
        from: Long,
        rules: PostRules,
        sent: List<Long>,
        zone: ZoneId,
    ): Long {
        val perDay = rules.perDay.coerceAtLeast(1)
        val used = sent.groupingBy { day(it, zone) }.eachCount()
        var at = Instant.ofEpochMilli(from).atZone(zone)
        // A year of full days cannot happen; the bound only keeps a broken clock from spinning.
        repeat(LOOKS) {
            val full = (used[at.toLocalDate()] ?: 0) >= perDay
            if (!full && rules.open(at.hour)) return at.toInstant().toEpochMilli()
            at = if (full) at.toLocalDate().plusDays(1).atStartOfDay(zone) else at.plusHours(1).withMinute(0).withSecond(0).withNano(0)
        }
        return at.toInstant().toEpochMilli()
    }

    /** Several posts of one account never leave in one go: each sent one counts before the next is looked at. */
    fun sentOn(
        state: SocialState,
        n: Network,
    ): List<Long> = state.posts.filter { it.network == n && (it.state == PostState.SENT || it.state == PostState.SENDING || it.state == PostState.UNSURE) }.mapNotNull { it.done }

    private fun day(
        at: Long,
        zone: ZoneId,
    ): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()

    private const val LOOKS = 24 * 400
}

/** How long the text is for its network; X counts every link as 23 and wide signs twice. */
fun postLength(
    n: Network,
    text: String,
): Int =
    when (n) {
        Network.X -> {
            val links = LINK.findAll(text).toList()
            val rest = LINK.replace(text, "")
            rest.codePoints().map { c -> if (SHORT.any { c in it }) 1 else 2 }.sum() + links.size * 23
        }
        Network.BLUESKY ->
            java.text.BreakIterator.getCharacterInstance().run {
                setText(text)
                generateSequence { next().takeIf { it != java.text.BreakIterator.DONE } }.count()
            }
        else -> text.length
    }

/** The characters X counts as one; every other is two. */
private val SHORT = listOf(0..0x10FF, 0x2000..0x200D, 0x2010..0x201F, 0x2032..0x2037)

private val LINK = Regex("""https?://\S+""")
