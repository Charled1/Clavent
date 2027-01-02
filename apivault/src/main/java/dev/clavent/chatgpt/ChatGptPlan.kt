package dev.clavent.chatgpt

import dev.clavent.settings.ProviderSecrets
import dev.clavent.social.SocialHttp
import dev.clavent.social.WebReply
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.io.IOException
import java.math.BigInteger
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import java.util.UUID

enum class PlanTrouble {
    NETWORK,

    /** The user said no, or closed the page. */
    DENIED,

    /** Signed in, but the right to use the plan was not given. */
    NO_PLAN_RIGHT,

    /** The answer did not hold what it must; nothing was kept. */
    REFUSED,

    /** The sign-in ended; the user signs in again. */
    ENDED,
}

class PlanException(val why: PlanTrouble, cause: Throwable? = null) : IOException("chatgpt: $why", cause)

/** One ChatGPT account on this phone. Kept whole and only in the Keystore-encrypted [ProviderSecrets]. */
@Serializable
data class PlanAccount(
    val subject: String,
    val email: String = "",
    val clientId: String,
    val access: String,
    val refresh: String? = null,
    val endsAt: Long,
)

class PlanSignIn internal constructor(
    val page: String,
    internal val redirect: String,
    internal val clientId: String?,
    internal val state: String,
    internal val nonce: String,
    internal val verifier: String,
)

data class PlanModel(
    val slug: String,
    val name: String,
)

/**
 * The user's own ChatGPT plan for the open-source app, the way OpenAI describes it (a preview): the phone's own browser,
 * a registration made for this user, PKCE and no secret. It gives the right to ask models, not to read their chats.
 * Blocking; nothing is logged.
 */
class ChatGptPlan(
    private val secrets: ProviderSecrets,
    private val http: SocialHttp,
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
) {
    fun account(): PlanAccount? = secrets.get(NAME)?.let { runCatching { json.decodeFromString(PlanAccount.serializer(), it) }.getOrNull() }

    /** [redirect] is the loopback door's exact address; it goes into both requests unchanged. */
    fun begin(redirect: String): PlanSignIn {
        val known = secrets.get(CLIENT)
        val verifier = fresh()
        val state = fresh()
        val nonce = fresh()
        val asked =
            buildMap {
                put("client_id", known ?: NEW_CLIENT)
                if (known == null) put("agent_name_hint", "Clavent")
                put("ext_agent_host_id", host())
                put("response_type", "code")
                put("redirect_uri", redirect)
                put("resource", RESOURCE)
                put("scope", "openid profile email offline_access resource.invoke $PLAN_RIGHT")
                put("state", state)
                put("nonce", nonce)
                put("code_challenge", b64(sha(verifier.toByteArray())))
                put("code_challenge_method", "S256")
            }
        return PlanSignIn("$AUTHORIZE?" + form(asked), redirect, known, state, nonce, verifier)
    }

    fun finish(
        sign: PlanSignIn,
        back: String,
    ): PlanAccount {
        val said = query(back)
        // An answer that is not to this very question says nothing, not even no.
        if (said["state"] != sign.state) throw PlanException(PlanTrouble.REFUSED)
        if (said["error"] == "access_denied") throw PlanException(PlanTrouble.DENIED)
        val code = said["code"] ?: throw PlanException(PlanTrouble.REFUSED)
        val client = sign.clientId ?: said["client_id"]?.takeIf { it != NEW_CLIENT } ?: throw PlanException(PlanTrouble.REFUSED)
        val o =
            token(
                mapOf("grant_type" to "authorization_code", "client_id" to client, "code" to code, "code_verifier" to sign.verifier, "redirect_uri" to sign.redirect, "resource" to RESOURCE),
            )
        val who = verified(o.text("id_token") ?: throw PlanException(PlanTrouble.REFUSED), client, sign.nonce)
        if (PLAN_RIGHT !in o.text("scope").orEmpty().split(' ')) throw PlanException(PlanTrouble.NO_PLAN_RIGHT)
        val made = PlanAccount(who.text("sub")!!, who.text("email").orEmpty(), client, o.text("access_token") ?: throw PlanException(PlanTrouble.REFUSED), o.text("refresh_token"), ends(o))
        secrets.putSync(CLIENT, client)
        keep(made)
        return made
    }

    /** A token that still holds for a while; the refresh token turns with every use, so one at a time. */
    @Synchronized
    fun access(): String {
        val a = account() ?: throw PlanException(PlanTrouble.ENDED)
        if (a.endsAt - clock() > MARGIN) return a.access
        val refresh = a.refresh ?: throw ended()
        val o = token(mapOf("grant_type" to "refresh_token", "client_id" to a.clientId, "refresh_token" to refresh, "resource" to RESOURCE), refreshing = true)
        val next = a.copy(access = o.text("access_token") ?: throw PlanException(PlanTrouble.REFUSED), refresh = o.text("refresh_token") ?: refresh, endsAt = ends(o))
        keep(next)
        return next.access
    }

    fun models(): List<PlanModel> {
        val o = read(http.send("$RESOURCE/models", mapOf("Authorization" to "Bearer ${access()}"), null))
        return (o["models"] as? JsonArray).orEmpty().mapNotNull { m ->
            val x = m as? JsonObject ?: return@mapNotNull null
            val slug = x.text("slug") ?: return@mapNotNull null
            PlanModel(slug, x.text("display_name") ?: slug).takeIf { x.text("visibility") == "list" }
        }
    }

    /** True when OpenAI said the session is over; either way nothing is left on the phone. */
    @Synchronized
    fun signOut(): Boolean {
        val a = account() ?: return true
        val over =
            runCatching {
                val at = read(http.send(DISCOVERY, emptyMap(), null)).text("revocation_endpoint")?.takeIf(::ofOpenAi) ?: return@runCatching false
                http.send(at, FORM, form(mapOf("token" to (a.refresh ?: a.access), "token_type_hint" to if (a.refresh == null) "access_token" else "refresh_token", "client_id" to a.clientId)).toByteArray()).status == OK
            }.getOrDefault(false)
        secrets.putSync(NAME, null)
        return over
    }

    private fun token(
        body: Map<String, String>,
        refreshing: Boolean = false,
    ): JsonObject {
        val r = http.send(TOKEN, FORM, form(body).toByteArray())
        if (r.status in OK until MORE) return read(r)
        val why = runCatching { read(r.copy(OK)).let { it.text("error") ?: (it["error"] as? JsonObject)?.text("code") } }.getOrNull()
        if (refreshing && why in OVER) throw ended()
        throw PlanException(if (r.status >= BROKEN) PlanTrouble.NETWORK else PlanTrouble.REFUSED)
    }

    private fun ended(): PlanException {
        secrets.putSync(NAME, null)
        return PlanException(PlanTrouble.ENDED)
    }

    /** The identity is only taken from a token OpenAI signed, for this client, this attempt and this moment. */
    private fun verified(
        jwt: String,
        client: String,
        nonce: String,
    ): JsonObject {
        val parts = jwt.split('.')
        if (parts.size != 3) throw PlanException(PlanTrouble.REFUSED)
        try {
            val head = json.parseToJsonElement(String(UN64.decode(parts[0]))) as JsonObject
            if (head.text("alg") != "RS256") throw PlanException(PlanTrouble.REFUSED)
            val keysAt = read(http.send(DISCOVERY, emptyMap(), null)).text("jwks_uri")?.takeIf(::ofOpenAi) ?: throw PlanException(PlanTrouble.REFUSED)
            val key =
                (read(http.send(keysAt, emptyMap(), null))["keys"] as? JsonArray).orEmpty().map { it as JsonObject }
                    .firstOrNull { it.text("kid") == head.text("kid") && it.text("kty") == "RSA" } ?: throw PlanException(PlanTrouble.REFUSED)

            fun big(n: String) = BigInteger(1, UN64.decode(key.text(n)))
            val public = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(big("n"), big("e")))
            val good =
                Signature.getInstance("SHA256withRSA").run {
                    initVerify(public)
                    update("${parts[0]}.${parts[1]}".toByteArray())
                    verify(UN64.decode(parts[2]))
                }
            val said = json.parseToJsonElement(String(UN64.decode(parts[1]))) as JsonObject
            val aud = (said["aud"] as? JsonArray)?.map { (it as JsonPrimitive).content } ?: listOfNotNull(said.text("aud"))
            val now = clock() / SECOND
            val ends = (said["exp"] as? JsonPrimitive)?.longOrNull ?: 0
            val fromThem = good && said.text("iss")?.trimEnd('/') == ISSUER
            val forThis = client in aud && said.text("nonce") == nonce
            val valid = ends > now && !said.text("sub").isNullOrBlank()
            if (!fromThem || !forThis || !valid) {
                throw PlanException(PlanTrouble.REFUSED)
            }
            return said
        } catch (e: PlanException) {
            throw e
        } catch (e: IOException) {
            throw PlanException(PlanTrouble.NETWORK, e)
        } catch (e: Exception) {
            throw PlanException(PlanTrouble.REFUSED, e)
        }
    }

    private fun keep(a: PlanAccount) = secrets.putSync(NAME, json.encodeToString(PlanAccount.serializer(), a))

    /** Names this phone to OpenAI, made up once; it says nothing about the user and opens nothing. */
    private fun host(): String = secrets.get(HOST) ?: "urn:uuid:${UUID.randomUUID()}".also { secrets.putSync(HOST, it) }

    private fun ends(o: JsonObject) = clock() + ((o["expires_in"] as? JsonPrimitive)?.longOrNull ?: 0) * SECOND

    private fun read(r: WebReply): JsonObject {
        if (r.status !in OK until MORE) throw PlanException(if (r.status == 401) PlanTrouble.ENDED else PlanTrouble.NETWORK)
        return json.parseToJsonElement(r.body) as? JsonObject ?: throw PlanException(PlanTrouble.REFUSED)
    }

    private fun WebReply.copy(status: Int) = WebReply(status, body, headers)

    private fun fresh() = b64(ByteArray(32).also(random::nextBytes))

    private fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull

    companion object {
        const val NAME = "oauth.chatgpt"
        const val CLIENT = "oauth.chatgpt.client"
        const val HOST = "oauth.chatgpt.host"
        const val CALLBACK = "/auth/callback"
        const val RESOURCE = "https://api.openai.com/v1"

        /** The provider's id in the model list. */
        const val PROVIDER = "chatgpt"
        private const val ISSUER = "https://auth.openai.com"
        private const val AUTHORIZE = "$ISSUER/api/accounts/authorize"
        private const val TOKEN = "$ISSUER/api/accounts/oauth/token"
        private const val DISCOVERY = "$ISSUER/.well-known/openid-configuration"
        private const val NEW_CLIENT = "dynamic_agent_client"
        private const val PLAN_RIGHT = "chatgpt.tokens.use.direct"
        private const val OK = 200
        private const val MORE = 300
        private const val BROKEN = 500
        private const val SECOND = 1_000L
        private const val MARGIN = 5 * 60_000L
        private val FORM = mapOf("Content-Type" to "application/x-www-form-urlencoded")
        private val OVER = setOf("invalid_grant", "invalid_refresh_token", "token_expired", "refresh_token_expired", "refresh_token_invalidated", "refresh_token_reused")
        private val json = Json { ignoreUnknownKeys = true }
        private val UN64 = Base64.getUrlDecoder()

        private fun ofOpenAi(url: String) = runCatching { URI(url) }.getOrNull()?.let { it.scheme == "https" && (it.host == "openai.com" || it.host.endsWith(".openai.com")) } == true

        private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)

        private fun b64(b: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(b)

        private fun form(m: Map<String, String>) = m.entries.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }

        private fun query(url: String) =
            url.substringAfter('?', "").substringBefore('#').split('&').filter { '=' in it }
                .associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
    }
}
