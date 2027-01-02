package dev.clavent.social

import dev.clavent.settings.ProviderSecrets
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * A place the user posts to. [agent]: an official connection exists that a program on the phone may post through.
 * Instagram's needs a server and TikTok takes no personal tools, so there only the user posts. The screen of a site is
 * never tapped for a post: X forbids it, and it is the user's account that would be closed.
 */
enum class Network(
    val id: String,
    val title: String,
    val agent: Boolean,
    /** Longest text the official connection takes. */
    val most: Int,
    /** The app that is opened with the finished post. */
    val app: String,
) {
    X("x", "X", true, 280, "com.twitter.android"),
    BLUESKY("bluesky", "Bluesky", true, 300, "xyz.blueskyweb.app"),

    /** Signed in with the phone's own Google account. A post is one video: first line the title, the rest the description. */
    YOUTUBE("youtube", "YouTube", true, 5_000, "com.google.android.youtube"),
    LINKEDIN("linkedin", "LinkedIn", true, 3_000, "com.linkedin.android"),
    INSTAGRAM("instagram", "Instagram", false, 2_200, "com.instagram.android"),
    TIKTOK("tiktok", "TikTok", false, 2_200, "com.zhiliaoapp.musically"),
    ;

    companion object {
        fun of(id: String): Network? = entries.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) }
    }
}

/** Who presses "post" on an account: asked once, at its first post, and changed in Hesaplar. */
enum class Poster { AGENT, ME }

/** The user's word for one account. Hours are of the day, [from] included, [to] not; the same hour twice = the whole day. */
@Serializable
data class PostRules(
    val poster: Poster? = null,
    val perDay: Int = 2,
    val from: Int = 18,
    val to: Int = 21,
    /** Told ten minutes before, with "Durdur" on it. */
    val tell: Boolean = true,
) {
    fun open(hour: Int) =
        if (from == to) {
            true
        } else if (from < to) {
            hour in from until to
        } else {
            hour >= from || hour < to
        }
}

enum class PostState {
    /** Waits for the user's one answer: who posts here. */
    ASKING,

    /** Waits for its hour. */
    WAITING,

    /** The user was told that it goes out soon. */
    TOLD,

    /** Its request left; until an answer is written down nobody sends it a second time. */
    SENDING,

    /** Lies ready for the user's own tap. */
    READY,
    SENT,
    STOPPED,
    FAILED,

    /** The request left and no answer came: it may be out there. Only the user can look. */
    UNSURE,
}

@Serializable
data class Post(
    val id: String,
    val network: Network,
    val text: String,
    val media: String? = null,
    /** The subject in the user's own words; without one nothing is written. */
    val subject: String,
    /** The wished time, epoch millis. */
    val at: Long,
    val state: PostState = PostState.ASKING,
    val told: Long? = null,
    val done: Long? = null,
    val link: String? = null,
    val why: String? = null,
) {
    val open get() = state == PostState.ASKING || state == PostState.WAITING || state == PostState.TOLD
}

@Serializable
data class SocialState(
    val rules: Map<Network, PostRules> = emptyMap(),
    val posts: List<Post> = emptyList(),
) {
    fun rule(n: Network) = rules[n] ?: PostRules()
}

/** Rules and posts in one file; a file that cannot be read is set aside, never written over. */
class SocialBook(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    fun state(): SocialState {
        if (!file.exists()) return SocialState()
        return runCatching { json.decodeFromString(SocialState.serializer(), file.readText()) }.getOrElse {
            Files.move(file.toPath(), File(file.parentFile, "${file.name}.bozuk").toPath(), StandardCopyOption.REPLACE_EXISTING)
            SocialState()
        }
    }

    @Synchronized
    fun change(edit: (SocialState) -> SocialState): SocialState {
        val next = edit(state()).let { s -> s.copy(posts = s.posts.sortedBy { it.at }.let { all -> all.filter(Post::open) + all.filterNot(Post::open).takeLast(KEPT) }) }
        file.parentFile?.mkdirs()
        val fresh = File(file.parentFile, ".${file.name}.new")
        fresh.writeText(json.encodeToString(SocialState.serializer(), next))
        Files.move(fresh.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        return next
    }

    fun post(id: String) = state().posts.firstOrNull { it.id == id }

    private companion object {
        const val KEPT = 200
    }
}

/** What a sign-in left behind. Not a data class: its text form must never carry a token. */
@Serializable
class SocialToken(
    val access: String,
    val refresh: String? = null,
    val endsAt: Long? = null,
    /** The name shown to the user, and the id the network posts under. */
    val name: String = "",
    val self: String = "",
    /** Bluesky: the key the token is bound to, and the user's own server. */
    val key: String? = null,
    val server: String? = null,
)

/** The sign-ins' one place: the Keystore-encrypted [ProviderSecrets], outside `api_key.` like GitHub's. */
class SocialTokens(private val secrets: ProviderSecrets) {
    fun get(n: Network): SocialToken? = secrets.get(name(n))?.let { runCatching { Json.decodeFromString(SocialToken.serializer(), it) }.getOrNull() }

    /** Durable before returning: a renewed token has already ended the one before it. */
    fun put(
        n: Network,
        token: SocialToken?,
    ) = secrets.putSync(name(n), token?.let { Json.encodeToString(SocialToken.serializer(), it) })

    private fun name(n: Network) = "oauth.social.${n.id}"
}
