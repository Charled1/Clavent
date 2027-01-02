package dev.clavent.social

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.math.BigInteger
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.UUID

enum class SocialTrouble {
    NETWORK,

    /** The user said no in the browser. */
    DENIED,

    /** The client id or the app's own setting at the network is wrong or missing. */
    SETUP,

    /** The sign-in ended; the user signs in again. */
    ENDED,

    /** The network's limit or prepaid credit is used up. */
    LIMIT,

    /** The network would not take the post as it is. */
    REFUSED,

    /** The post left and no answer came. */
    UNSURE,
}

class SocialException(val why: SocialTrouble, cause: Throwable? = null) : IOException("social: $why", cause)

class WebReply(
    val status: Int,
    val body: String,
    val headers: Map<String, String> = emptyMap(),
)

/** One request; [body] null reads. The real one is [SocialWire]. */
fun interface SocialHttp {
    fun send(
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
    ): WebReply
}

/** Where a network lets a public client (one with no secret) sign the user in, and where it answers. */
class Doors(
    val authorize: String,
    val token: String,
    val scope: String,
    /** The answer comes to a door on the phone itself, as LinkedIn wants; else to the app's own link. */
    val loopback: Boolean = false,
)

object SocialApps {
    /** The way back from the browser. */
    const val REDIRECT = "dev.clavent:/oauth"

    /**
     * The page that says who Clavent is to Bluesky (docs/social/bluesky-client.json). Bluesky takes only a way back that is
     * the page's own host turned round, so this one differs. The user sees neither.
     */
    const val BLUESKY_CLIENT = "https://charled1.github.io/clavent/bluesky-client.json"
    const val BLUESKY_REDIRECT = "io.github.charled1:/oauth"

    /**
     * Who Clavent is to each network: one public id for everybody, put in by the project's owner once the network has given
     * it. A network that is not here has no sign-in yet, and no page may offer one.
     */
    private val ids: Map<Network, String> = emptyMap()

    fun client(n: Network): String? = ids[n]

    /** The user can sign in here and let the agent post. */
    fun opens(n: Network): Boolean = n.agent && n in ids

    /** X's page for writing a post, with the words in it. Nothing is posted until the user presses the button there. */
    fun xPage(text: String): String = "https://x.com/intent/tweet?text=" + java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    fun redirect(n: Network): String = if (n == Network.BLUESKY) BLUESKY_REDIRECT else REDIRECT

    fun doors(n: Network): Doors? =
        when (n) {
            Network.X -> Doors("https://x.com/i/oauth2/authorize", "https://api.x.com/2/oauth2/token", "tweet.read tweet.write users.read media offline.access")
            Network.LINKEDIN ->
                Doors("https://www.linkedin.com/oauth/native-pkce/authorization", "https://www.linkedin.com/oauth/v2/accessToken", "openid profile w_member_social", loopback = true)
            Network.BLUESKY -> Doors("https://bsky.social/oauth/authorize", "https://bsky.social/oauth/token", "atproto transition:generic")
            else -> null
        }
}

/** A sign-in on its way: it lives in memory until the browser comes back, and only its own answer fits it. */
class SignIn(
    val network: Network,
    val page: String,
    val redirect: String,
    internal val clientId: String,
    internal val state: String,
    internal val verifier: String,
    internal val key: DpopKey? = null,
)

/**
 * Signs in with PKCE and no secret, in the phone's own browser. The password is never seen here; what comes back is a
 * token for exactly the asked rights. Blocking; nothing is logged.
 */
class SocialAuth(
    private val http: SocialHttp,
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
) {
    private val dpop = Dpop(http, clock)

    fun begin(
        n: Network,
        clientId: String,
        redirect: String = SocialApps.redirect(n),
    ): SignIn {
        val doors = SocialApps.doors(n) ?: throw SocialException(SocialTrouble.SETUP)
        if (clientId.isBlank()) throw SocialException(SocialTrouble.SETUP)
        val state = token()
        val verifier = token()
        val ask =
            linkedMapOf(
                "response_type" to "code",
                "client_id" to clientId,
                "redirect_uri" to redirect,
                "scope" to doors.scope,
                "state" to state,
                "code_challenge" to b64(sha256(verifier)),
                "code_challenge_method" to "S256",
            )
        if (n != Network.BLUESKY) return SignIn(n, "${doors.authorize}?${form(ask)}", redirect, clientId, state, verifier)
        // Bluesky takes the question itself first and gives back a name for it.
        val key = DpopKey.fresh()
        val said = json(dpop.post("https://bsky.social/oauth/par", FORM, form(ask).toByteArray(), key))
        val name = said.text("request_uri") ?: throw SocialException(SocialTrouble.SETUP)
        return SignIn(n, "${doors.authorize}?${form(mapOf("client_id" to clientId, "request_uri" to name))}", redirect, clientId, state, verifier, key)
    }

    /** [back]: the address the browser came back with. An answer to another question is refused. */
    fun finish(
        sign: SignIn,
        back: String,
    ): SocialToken {
        val said = query(back)
        if (!MessageDigest.isEqual(said["state"].orEmpty().toByteArray(), sign.state.toByteArray())) throw SocialException(SocialTrouble.DENIED)
        if (said["error"] != null) throw SocialException(SocialTrouble.DENIED)
        if (sign.network == Network.BLUESKY && said["iss"] != BSKY) throw SocialException(SocialTrouble.DENIED)
        val code = said["code"] ?: throw SocialException(SocialTrouble.DENIED)
        val form =
            mapOf(
                "grant_type" to "authorization_code",
                "code" to code,
                "redirect_uri" to sign.redirect,
                "client_id" to sign.clientId,
                "code_verifier" to sign.verifier,
            )
        return named(sign.network, granted(sign.network, form, sign.key), sign.key)
    }

    /** A new token for one that ends, or null while it still holds. LinkedIn gives none: the user signs in again. */
    fun fresh(
        n: Network,
        clientId: String,
        old: SocialToken,
    ): SocialToken? {
        val ends = old.endsAt ?: return null
        if (clock() < ends - EARLY_MS) return null
        val refresh = old.refresh ?: if (clock() < ends) return null else throw SocialException(SocialTrouble.ENDED)
        val key = old.key?.let(DpopKey::read)
        val said = granted(n, mapOf("grant_type" to "refresh_token", "refresh_token" to refresh, "client_id" to clientId), key)
        return token(said, old.name, old.self, old.key, old.server, old.refresh)
    }

    private fun granted(
        n: Network,
        form: Map<String, String>,
        key: DpopKey?,
    ): JsonObject {
        val url = SocialApps.doors(n)!!.token
        val body = form(form).toByteArray()
        val reply = if (key != null) dpop.post(url, FORM, body, key) else http.send(url, mapOf("Content-Type" to FORM), body)
        if (reply.status in BAD) {
            val renewal = form["grant_type"] == "refresh_token"
            throw SocialException(if (renewal || json(reply).text("error") == "invalid_grant") SocialTrouble.ENDED else SocialTrouble.SETUP)
        }
        if (reply.status != OK) throw SocialException(SocialTrouble.NETWORK)
        return json(reply).also { if (it.text("access_token") == null) throw SocialException(SocialTrouble.SETUP) }
    }

    /** Whose token it is, asked from the network itself. */
    private fun named(
        n: Network,
        said: JsonObject,
        key: DpopKey?,
    ): SocialToken {
        val bearer = mapOf("Authorization" to "Bearer ${said.text("access_token")}")
        return when (n) {
            Network.X -> {
                val me = json(read("https://api.x.com/2/users/me", bearer))["data"] as? JsonObject
                token(said, "@" + (me?.text("username") ?: throw SocialException(SocialTrouble.NETWORK)), me.text("id").orEmpty())
            }
            Network.LINKEDIN -> {
                val me = json(read("https://api.linkedin.com/v2/userinfo", bearer))
                token(said, me.text("name").orEmpty(), me.text("sub") ?: throw SocialException(SocialTrouble.NETWORK))
            }
            else -> {
                val did = said.text("sub").orEmpty()
                if (!did.startsWith("did:") || "atproto" !in said.text("scope").orEmpty().split(' ')) throw SocialException(SocialTrouble.DENIED)
                val (handle, server) = home(did)
                token(said, "@$handle", did, key!!.text(), server)
            }
        }
    }

    /** The user's own server, from their public record; it must itself name Bluesky as the one that signs in. */
    private fun home(did: String): Pair<String, String> {
        val url =
            when {
                DID_PLC.matches(did) -> "https://plc.directory/$did"
                DID_WEB.matches(did) -> "https://${did.removePrefix("did:web:")}/.well-known/did.json"
                else -> throw SocialException(SocialTrouble.DENIED)
            }
        val doc = json(read(url, emptyMap()))
        val server =
            (doc["service"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().firstOrNull { it.text("id").orEmpty().endsWith("#atproto_pds") }
                ?.text("serviceEndpoint")?.trimEnd('/')?.takeIf { HTTPS_HOST.matches(it) } ?: throw SocialException(SocialTrouble.DENIED)
        val guards = json(read("$server/.well-known/oauth-protected-resource", emptyMap()))["authorization_servers"] as? JsonArray
        if (guards?.any { (it as? JsonPrimitive)?.contentOrNull == BSKY } != true) throw SocialException(SocialTrouble.DENIED)
        val handle = (doc["alsoKnownAs"] as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.contentOrNull }?.removePrefix("at://")
        return (handle ?: did) to server
    }

    private fun read(
        url: String,
        headers: Map<String, String>,
    ) = http.send(url, headers, null).also { if (it.status != OK) throw SocialException(SocialTrouble.NETWORK) }

    private fun token(
        said: JsonObject,
        name: String,
        self: String,
        key: String? = null,
        server: String? = null,
        refresh: String? = null,
    ) = SocialToken(
        said.text("access_token")!!,
        said.text("refresh_token") ?: refresh,
        (said["expires_in"] as? JsonPrimitive)?.longOrNull?.let { clock() + it * 1_000 },
        name,
        self,
        key,
        server,
    )

    private fun token() = b64(ByteArray(32).also(random::nextBytes))

    companion object {
        const val BSKY = "https://bsky.social"
        internal const val FORM = "application/x-www-form-urlencoded"
        private const val OK = 200
        private val BAD = 400..403
        private const val EARLY_MS = 60_000L
        private val DID_PLC = Regex("did:plc:[a-z2-7]{24}")
        private val DID_WEB = Regex("""did:web:[a-z0-9.-]+\.[a-z]{2,}""")
        private val HTTPS_HOST = Regex("""https://[a-z0-9.-]+\.[a-z]{2,}""")

        internal fun form(m: Map<String, String>) = m.entries.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

        internal fun query(url: String): Map<String, String> =
            url.substringAfter('?', "").substringBefore('#').split('&').filter { '=' in it }.associate {
                URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
            }
    }
}

/** The key a Bluesky token is bound to: whoever has only the token can do nothing with it. */
class DpopKey private constructor(private val private: ECPrivateKey, private val x: BigInteger, private val y: BigInteger) {
    fun text() = listOf(b64(private.encoded), b64(x.fixed()), b64(y.fixed())).joinToString(".")

    fun proof(
        method: String,
        url: String,
        at: Long,
        nonce: String?,
        access: String?,
    ): String {
        val head =
            buildJsonObject {
                put("typ", "dpop+jwt")
                put("alg", "ES256")
                putJsonObject("jwk") {
                    put("kty", "EC")
                    put("crv", "P-256")
                    put("x", b64(x.fixed()))
                    put("y", b64(y.fixed()))
                }
            }
        val body =
            buildJsonObject {
                put("jti", UUID.randomUUID().toString())
                put("htm", method)
                put("htu", url.substringBefore('?'))
                put("iat", at / 1_000)
                nonce?.let { put("nonce", it) }
                access?.let { put("ath", b64(sha256(it))) }
            }
        val said = "${b64(head.toString().toByteArray())}.${b64(body.toString().toByteArray())}"
        val der =
            Signature.getInstance("SHA256withECDSA").run {
                initSign(private)
                update(said.toByteArray())
                sign()
            }
        return "$said.${b64(plain(der))}"
    }

    companion object {
        private const val SIDE = 32

        fun fresh(): DpopKey {
            val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
            val open = pair.public as ECPublicKey
            return DpopKey(pair.private as ECPrivateKey, open.w.affineX, open.w.affineY)
        }

        fun read(text: String): DpopKey {
            val (k, x, y) = text.split('.').map { Base64.getUrlDecoder().decode(it) }
            return DpopKey(KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(k)) as ECPrivateKey, BigInteger(1, x), BigInteger(1, y))
        }

        private fun BigInteger.fixed(): ByteArray = toByteArray().dropWhile { it == 0.toByte() }.let { ByteArray(SIDE - it.size) + it.toByteArray() }

        /** Java signs in DER, a token wants the two numbers side by side. */
        internal fun plain(der: ByteArray): ByteArray {
            var at = if (der[1].toInt() and 0x80 != 0) 3 else 2

            fun number(): ByteArray {
                val size = der[at + 1].toInt()
                return BigInteger(1, der.copyOfRange(at + 2, at + 2 + size)).fixed().also { at += 2 + size }
            }
            return number() + number()
        }
    }
}

/** Sends with a proof, and once more when the server hands out its nonce. */
internal class Dpop(
    private val http: SocialHttp,
    private val clock: () -> Long,
) {
    private val nonces = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun post(
        url: String,
        type: String,
        body: ByteArray,
        key: DpopKey,
        access: String? = null,
    ): WebReply {
        val host = URI(url).host

        fun once(): WebReply {
            val headers = mutableMapOf("Content-Type" to type, "DPoP" to key.proof("POST", url, clock(), nonces[host], access))
            access?.let { headers["Authorization"] = "DPoP $it" }
            return http.send(url, headers, body).also { r -> r.header("DPoP-Nonce")?.let { nonces[host] = it } }
        }
        val before = nonces[host]
        val first = once()
        // The nonce refusal comes before anything is done, so asking again cannot post twice.
        val wantsNonce = (first.status == 400 || first.status == 401) && "use_dpop_nonce" in first.body + first.header("WWW-Authenticate").orEmpty()
        return if (wantsNonce && nonces[host] != before) once() else first
    }
}

internal fun WebReply.header(name: String) = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

internal fun json(r: WebReply): JsonObject = runCatching { Json.parseToJsonElement(r.body) as JsonObject }.getOrElse { throw SocialException(SocialTrouble.NETWORK) }

internal fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull

internal fun b64(b: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(b)

internal fun sha256(s: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
