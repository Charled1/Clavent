package dev.clavent.social

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.UUID

/** Posts through the networks' own programming doors, and never through their screens. */
class OfficialSender(
    private val http: SocialHttp,
    private val clock: () -> Long = System::currentTimeMillis,
) : PostSender {
    private val dpop = Dpop(http, clock)

    override fun send(
        post: Post,
        token: SocialToken,
    ): String =
        when (post.network) {
            Network.X -> x(post, token)
            Network.BLUESKY -> bluesky(post, token)
            Network.LINKEDIN -> linkedin(post, token)
            Network.YOUTUBE -> youtube(post, token)
            else -> throw SocialException(SocialTrouble.SETUP)
        }

    private fun x(
        post: Post,
        token: SocialToken,
    ): String {
        val bearer = mapOf("Authorization" to "Bearer ${token.access}")
        val media =
            post.media?.let(::picture)?.let { (bytes, type) ->
                val edge = "clavent-${UUID.randomUUID()}"
                val body =
                    "--$edge\r\nContent-Disposition: form-data; name=\"media_category\"\r\n\r\ntweet_image\r\n--$edge\r\nContent-Disposition: form-data; name=\"media\"; filename=\"resim\"\r\nContent-Type: $type\r\n\r\n"
                        .toByteArray() + bytes + "\r\n--$edge--\r\n".toByteArray()
                val said = before { http.send("https://api.x.com/2/media/upload", bearer + ("Content-Type" to "multipart/form-data; boundary=$edge"), body) }
                (said["data"] as? JsonObject)?.text("id") ?: throw SocialException(SocialTrouble.REFUSED)
            }
        val body =
            buildJsonObject {
                put("text", post.text)
                if (media != null) putJsonObject("media") { putJsonArray("media_ids") { add(media) } }
            }
        val said = after { http.send("https://api.x.com/2/tweets", bearer + JSON, body.toString().toByteArray()) }
        val id = (json(said)["data"] as? JsonObject)?.text("id")?.filter(Char::isDigit)
        return "https://x.com/i/status/$id"
    }

    private fun bluesky(
        post: Post,
        token: SocialToken,
    ): String {
        val key = DpopKey.read(token.key ?: throw SocialException(SocialTrouble.ENDED))
        val server = token.server ?: throw SocialException(SocialTrouble.ENDED)
        val blob =
            post.media?.let(::picture)?.let { (bytes, type) ->
                before { dpop.post("$server/xrpc/com.atproto.repo.uploadBlob", type, bytes, key, token.access) }["blob"] ?: throw SocialException(SocialTrouble.REFUSED)
            }
        val body =
            buildJsonObject {
                put("repo", token.self)
                put("collection", "app.bsky.feed.post")
                putJsonObject("record") {
                    put("\$type", "app.bsky.feed.post")
                    put("text", post.text)
                    put("createdAt", Instant.ofEpochMilli(clock()).toString())
                    links(post.text).takeIf { it.isNotEmpty() }?.let { put("facets", it) }
                    if (blob != null) {
                        putJsonObject("embed") {
                            put("\$type", "app.bsky.embed.images")
                            putJsonArray("images") {
                                addJsonObject {
                                    put("alt", "")
                                    put("image", blob)
                                }
                            }
                        }
                    }
                }
            }
        val said = after { dpop.post("$server/xrpc/com.atproto.repo.createRecord", "application/json", body.toString().toByteArray(), key, token.access) }
        return "https://bsky.app/profile/${token.self}/post/${json(said).text("uri").orEmpty().substringAfterLast('/')}"
    }

    private fun linkedin(
        post: Post,
        token: SocialToken,
    ): String {
        if (post.media != null) throw SocialException(SocialTrouble.REFUSED)
        val body =
            buildJsonObject {
                put("author", "urn:li:person:${token.self}")
                // Its text has signs of its own; left alone they would change what the user wrote.
                put("commentary", post.text.replace(OWN_SIGNS) { "\\${it.value}" })
                put("visibility", "PUBLIC")
                putJsonObject("distribution") {
                    put("feedDistribution", "MAIN_FEED")
                    putJsonArray("targetEntities") {}
                    putJsonArray("thirdPartyDistributionChannels") {}
                }
                put("lifecycleState", "PUBLISHED")
                put("isReshareDisabledByAuthor", false)
            }
        val headers = mapOf("Authorization" to "Bearer ${token.access}", "X-Restli-Protocol-Version" to "2.0.0", "LinkedIn-Version" to LINKEDIN_VERSION) + JSON
        val said = after { http.send("https://api.linkedin.com/rest/posts", headers, body.toString().toByteArray()) }
        return "https://www.linkedin.com/feed/update/${said.header("x-restli-id").orEmpty()}"
    }

    /** Title and film leave in one request, so there is never a video without its words. */
    private fun youtube(
        post: Post,
        token: SocialToken,
    ): String {
        val file = post.media?.let(::File)
        val type = file?.let { FILMS[it.extension.lowercase()] }
        if (type == null || !file.isFile || file.length() > FILM_MOST) throw SocialException(SocialTrouble.REFUSED)
        val about =
            buildJsonObject {
                putJsonObject("snippet") {
                    // YouTube takes no angle brackets in either.
                    put("title", post.text.lineSequence().first().filterNot { it in "<>" }.take(TITLE_MOST))
                    put("description", post.text.substringAfter('\n', "").trim().filterNot { it in "<>" })
                }
                putJsonObject("status") {
                    put("privacyStatus", "public")
                    put("selfDeclaredMadeForKids", false)
                }
            }
        val edge = "clavent-${UUID.randomUUID()}"
        val body =
            "--$edge\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$about\r\n--$edge\r\nContent-Type: $type\r\n\r\n".toByteArray() +
                file.readBytes() + "\r\n--$edge--\r\n".toByteArray()
        val headers = mapOf("Authorization" to "Bearer ${token.access}", "Content-Type" to "multipart/related; boundary=$edge")
        val said = after { http.send("https://www.googleapis.com/upload/youtube/v3/videos?uploadType=multipart&part=snippet,status", headers, body) }
        return "https://youtu.be/${json(said).text("id")?.filter { it.isLetterOrDigit() || it in "-_" }.orEmpty()}"
    }

    /** Nothing is public yet: any trouble may be tried again. */
    private fun before(call: () -> WebReply): JsonObject {
        val r =
            try {
                call()
            } catch (e: IOException) {
                throw SocialException(SocialTrouble.NETWORK, e)
            }
        if (r.status !in DONE) throw SocialException(why(r.status))
        return json(r)
    }

    /** The post itself: a lost answer or a server's own fault may mean that it is out there. */
    private fun after(call: () -> WebReply): WebReply {
        val r =
            try {
                call()
            } catch (e: IOException) {
                throw SocialException(SocialTrouble.UNSURE, e)
            }
        if (r.status !in DONE) throw SocialException(if (r.status >= SERVER) SocialTrouble.UNSURE else why(r.status))
        return r
    }

    private fun why(status: Int) =
        when (status) {
            401 -> SocialTrouble.ENDED
            402, 429 -> SocialTrouble.LIMIT
            in 400..499 -> SocialTrouble.REFUSED
            else -> SocialTrouble.NETWORK
        }

    private fun picture(path: String): Pair<ByteArray, String> {
        val file = File(path)
        val type = TYPES[file.extension.lowercase()]
        if (type == null || !file.isFile || file.length() > PICTURE_MOST) throw SocialException(SocialTrouble.REFUSED)
        return file.readBytes() to type
    }

    companion object {
        private val JSON = mapOf("Content-Type" to "application/json")
        private val DONE = 200..299
        private const val SERVER = 500
        private const val LINKEDIN_VERSION = "202611"
        private const val PICTURE_MOST = 976_000L
        private val TYPES = mapOf("jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "webp" to "image/webp")
        private const val TITLE_MOST = 100
        internal const val FILM_MOST = 48L * 1024 * 1024
        internal val FILMS = mapOf("mp4" to "video/mp4", "webm" to "video/webm", "mov" to "video/quicktime", "3gp" to "video/3gpp")
        private val OWN_SIGNS = Regex("""[\\|{}@\[\]()<>#*_~]""")
        private val LINK = Regex("""https?://[^\s)]+""")

        /** Bluesky wants every link marked, counted in bytes. */
        internal fun links(text: String) =
            buildJsonArray {
                LINK.findAll(text).forEach { m ->
                    val from = text.substring(0, m.range.first).toByteArray().size
                    addJsonObject {
                        putJsonObject("index") {
                            put("byteStart", from)
                            put("byteEnd", from + m.value.toByteArray().size)
                        }
                        putJsonArray("features") {
                            addJsonObject {
                                put("\$type", "app.bsky.richtext.facet#link")
                                put("uri", m.value)
                            }
                        }
                    }
                }
            }
    }
}
