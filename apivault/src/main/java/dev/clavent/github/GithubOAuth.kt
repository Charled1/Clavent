package dev.clavent.github

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.IOException

/**
 * Clavent's own OAuth App on GitHub (ADR-0129). The id is public and belongs in the source; the app has no use for its
 * secret, which must never be put here. With an empty id the page says that signing in is not open yet.
 */
object GithubApp {
    const val CLIENT_ID = "Ov23liVcib0nnlA63uOb"

    /** Repositories, private ones too, and the name of the account. */
    const val SCOPE = "repo read:user"

    /** Where the user types the code. Fixed here: an address in an answer is never opened. */
    const val DEVICE_PAGE = "https://github.com/login/device"

    /** Where the user takes the permission back at GitHub itself. */
    fun permissionPage(clientId: String = CLIENT_ID) = "https://github.com/settings/connections/applications/$clientId"
}

enum class GithubTrouble {
    NETWORK,

    /** The code was not typed in time. */
    LATE,

    /** The user said no at GitHub. */
    DENIED,

    /** The OAuth App itself is wrong: unknown id, or its device flow is off. */
    SETUP,

    /** The sign-in was taken back or ran out. */
    ENDED,
}

class GithubException(val why: GithubTrouble) : IOException("github: $why")

/** One sign-in being made. [device] is as good as the token until the code runs out, so it is never shown or logged. */
class DeviceCode(
    val device: String,
    val user: String,
    val seconds: Long,
    val interval: Long,
)

sealed interface GithubAnswer {
    class Granted(val token: GithubToken) : GithubAnswer

    data object Wait : GithubAnswer

    /** Asked too often; [interval] is what GitHub wants from now on, when it says so. */
    data class Slower(val interval: Long?) : GithubAnswer

    data class Refused(val why: GithubTrouble) : GithubAnswer
}

class GithubReply(val status: Int, val body: String)

/** One request to GitHub: a form that is posted, or none for a plain read. */
fun interface GithubHttp {
    fun send(
        url: String,
        form: Map<String, String>?,
        bearer: String?,
    ): GithubReply
}

/** GitHub's device flow (RFC 8628), the renewal of a token that ends, and whose token it is. Blocking; nothing is logged. */
class GithubOAuth(
    private val clientId: String = GithubApp.CLIENT_ID,
    private val http: GithubHttp = GithubWire,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val ready: Boolean get() = clientId.isNotBlank()

    fun begin(): DeviceCode {
        val said = ask(DEVICE_CODE, mapOf("client_id" to clientId, "scope" to GithubApp.SCOPE))
        val device = said.text("device_code")
        val user = said.text("user_code")
        if (device == null || user == null) throw GithubException(GithubTrouble.SETUP)
        return DeviceCode(device, user, said.number("expires_in") ?: CODE_SECONDS, (said.number("interval") ?: INTERVAL).coerceAtLeast(1))
    }

    fun poll(code: DeviceCode): GithubAnswer = token(mapOf("client_id" to clientId, "device_code" to code.device, "grant_type" to DEVICE_GRANT))

    /** A token from the device flow is renewed without the app's secret. */
    fun renew(refresh: String): GithubAnswer = token(mapOf("client_id" to clientId, "grant_type" to "refresh_token", "refresh_token" to refresh))

    /** The account's name. [GithubTrouble.ENDED] when GitHub no longer takes the token. */
    fun whoAmI(access: String): String {
        val reply = http.send(USER, null, access)
        if (reply.status == UNAUTHORIZED) throw GithubException(GithubTrouble.ENDED)
        return json(reply).text("login") ?: throw GithubException(GithubTrouble.NETWORK)
    }

    private fun token(form: Map<String, String>): GithubAnswer {
        val said = ask(ACCESS_TOKEN, form)
        val access = said.text("access_token")
        if (access != null) {
            return GithubAnswer.Granted(GithubToken(access, said.text("refresh_token"), said.number("expires_in")?.let { clock() + it * 1000 }))
        }
        return when (said.text("error")) {
            "authorization_pending" -> GithubAnswer.Wait
            "slow_down" -> GithubAnswer.Slower(said.number("interval"))
            // GitHub's page names it both ways.
            "expired_token", "token_expired" -> GithubAnswer.Refused(GithubTrouble.LATE)
            "access_denied" -> GithubAnswer.Refused(GithubTrouble.DENIED)
            "bad_refresh_token" -> GithubAnswer.Refused(GithubTrouble.ENDED)
            null -> throw GithubException(GithubTrouble.NETWORK)
            else -> GithubAnswer.Refused(GithubTrouble.SETUP)
        }
    }

    private fun ask(
        url: String,
        form: Map<String, String>,
    ): JsonObject {
        val reply = http.send(url, form, null)
        // An unknown client id is answered with 404.
        if (reply.status == NOT_FOUND) throw GithubException(GithubTrouble.SETUP)
        return json(reply)
    }

    /** GitHub says what went wrong inside a normal answer; anything that is not JSON is a hiccup on the way. */
    private fun json(reply: GithubReply): JsonObject =
        runCatching { Json.parseToJsonElement(reply.body).jsonObject }.getOrNull()?.takeIf { reply.status < SERVER_ERROR }
            ?: throw GithubException(GithubTrouble.NETWORK)

    private fun JsonObject.text(name: String): String? = runCatching { this[name]?.jsonPrimitive?.contentOrNull }.getOrNull()?.ifBlank { null }

    private fun JsonObject.number(name: String): Long? = runCatching { this[name]?.jsonPrimitive?.longOrNull }.getOrNull()

    private companion object {
        const val DEVICE_CODE = "https://github.com/login/device/code"
        const val ACCESS_TOKEN = "https://github.com/login/oauth/access_token"
        const val USER = "https://api.github.com/user"
        const val DEVICE_GRANT = "urn:ietf:params:oauth:grant-type:device_code"
        const val CODE_SECONDS = 900L
        const val INTERVAL = 5L
        const val UNAUTHORIZED = 401
        const val NOT_FOUND = 404
        const val SERVER_ERROR = 500
    }
}
