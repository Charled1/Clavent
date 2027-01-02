package dev.clavent.social

import java.time.ZoneId
import java.util.UUID

/** What the phone does for the posts: notices, the clock, the record. */
interface SocialPhone {
    fun ask(post: Post)

    fun lay(post: Post)

    fun tell(
        post: Post,
        at: Long,
    )

    fun clear(post: Post)

    fun wake(at: Long?)

    fun record(
        post: Post,
        ok: Boolean,
    )
}

/** Sends through a network's official connection. */
fun interface PostSender {
    /** The post's address. Throws [SocialException]. */
    fun send(
        post: Post,
        token: SocialToken,
    ): String
}

/** The posts' one desk: drafts come in, the plan says what is next, and what left is never sent twice. */
class SocialDesk(
    private val book: SocialBook,
    private val token: (Network) -> SocialToken?,
    private val sender: PostSender,
    private val phone: SocialPhone,
    private val held: () -> Boolean = { false },
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    /** Networks where the agent could post at all; on the others the user is not asked who does. */
    private val opens: (Network) -> Boolean = Network::agent,
) {
    private fun SocialState.now(n: Network) = rule(n).let { if (opens(n)) it else it.copy(poster = Poster.ME) }

    fun state() = book.state()

    fun agentMay(n: Network) = opens(n)

    /** Null = taken; else why not. A post without the user's own subject is not taken. */
    fun draft(
        n: Network,
        text: String,
        subject: String,
        at: Long?,
        media: String?,
    ): Result<Post> {
        val said = text.trim()
        val long = postLength(n, said)
        val no =
            when {
                said.isEmpty() -> "the text is empty"
                subject.isBlank() -> "ask the user what the post is about; never choose a subject yourself"
                long > n.most -> "${n.title} takes ${n.most} signs, this has $long"
                n == Network.YOUTUBE && media?.substringAfterLast('.')?.lowercase() !in OfficialSender.FILMS -> "YouTube takes one video file (mp4, webm, mov, 3gp) in media"
                else -> null
            }
        if (no != null) return Result.failure(IllegalArgumentException(no))
        val rules = book.state().now(n)
        val post =
            Post(
                UUID.randomUUID().toString().take(8),
                n,
                said,
                media,
                subject.trim(),
                at ?: clock(),
                if (n.agent && rules.poster == null) PostState.ASKING else PostState.WAITING,
            )
        book.change { it.copy(posts = it.posts + post) }
        look()
        return Result.success(post)
    }

    /** The user's one answer for an account; every post of it that waited goes on. */
    fun choose(
        n: Network,
        poster: Poster,
    ) {
        rules(n) { it.copy(poster = poster) }
    }

    fun rules(
        n: Network,
        edit: (PostRules) -> PostRules,
    ) {
        book.change { s ->
            val next = edit(s.rule(n))
            s.copy(rules = s.rules + (n to next), posts = s.posts.map { if (it.network == n && it.state == PostState.ASKING && next.poster != null) it.copy(state = PostState.WAITING) else it })
        }
        look()
    }

    fun stop(id: String) = close(id, PostState.STOPPED)

    /** The user pressed "Paylaş" in the network's own app, by their own word. */
    fun mine(id: String) = close(id, PostState.SENT)

    fun edit(
        id: String,
        text: String,
    ): Boolean {
        val post = book.post(id) ?: return false
        val changeable = post.open || post.state == PostState.READY
        val fits = text.isNotBlank() && postLength(post.network, text.trim()) <= post.network.most
        if (!changeable || !fits) return false
        // A changed text is told again: the ten minutes belong to the words that go out.
        set(id) { it.copy(text = text.trim(), state = if (it.state == PostState.TOLD) PostState.WAITING else it.state, told = null) }
        look()
        return true
    }

    /** One look at every open post. Safe to call at any time, from any wake; one look at a time. */
    @Synchronized
    fun look() {
        var next: Long? = null
        for (id in book.state().posts.filter(Post::open).map { it.id }) {
            val s = book.state()
            val post = s.posts.firstOrNull { it.id == id } ?: continue
            val now = clock()
            val key = token(post.network)
            when (val step = PostPlan.step(post, s.now(post.network), now, PostPlan.sentOn(s, post.network), key != null, held(), zone())) {
                null -> phone.clear(post)
                PostStep.Ask -> phone.ask(post)
                PostStep.Lay -> phone.lay(set(id) { it.copy(state = PostState.READY) } ?: post)
                is PostStep.Wait -> next = minOf(next ?: step.until, step.until)
                is PostStep.Tell -> {
                    phone.tell(set(id) { it.copy(state = PostState.TOLD, told = now) } ?: post, step.at)
                    next = minOf(next ?: step.at, step.at)
                }
                PostStep.Send -> send(post, key ?: continue)
            }
        }
        phone.wake(next)
    }

    /** After a start: a post whose answer was never written down may be out there; it is not sent again. */
    fun recover() {
        book.change { s -> s.copy(posts = s.posts.map { if (it.state == PostState.SENDING) it.copy(state = PostState.UNSURE) else it }) }
        look()
    }

    private fun send(
        post: Post,
        key: SocialToken,
    ) {
        // Written down before it leaves.
        set(post.id) { it.copy(state = PostState.SENDING, done = clock()) }
        val end =
            try {
                val link = sender.send(post, key)
                set(post.id) { it.copy(state = PostState.SENT, link = link, done = clock()) }
            } catch (e: SocialException) {
                set(
                    post.id,
                ) { it.copy(state = if (e.why == SocialTrouble.UNSURE) PostState.UNSURE else PostState.FAILED, why = e.why.name, done = if (e.why == SocialTrouble.UNSURE) it.done else null) }
            }
        phone.clear(post)
        phone.record(end ?: post, end?.state == PostState.SENT)
    }

    private fun close(
        id: String,
        to: PostState,
    ): Boolean {
        val post = book.post(id) ?: return false
        if (!(post.open || post.state == PostState.READY)) return false
        set(id) { it.copy(state = to, done = clock()) }?.let {
            phone.clear(it)
            if (to == PostState.SENT) phone.record(it, true)
        }
        look()
        return true
    }

    private fun set(
        id: String,
        edit: (Post) -> Post,
    ): Post? = book.change { s -> s.copy(posts = s.posts.map { if (it.id == id) edit(it) else it }) }.posts.firstOrNull { it.id == id }
}
