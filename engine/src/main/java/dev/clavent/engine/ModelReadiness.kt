package dev.clavent.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** Whether the selected model can answer, as Settings says it (OpenCode audit P0.5); [READY] only after a success. */
enum class Readiness(val text: Int) {
    OFFLINE(R.string.ready_offline),
    ENGINE_FAILED(R.string.ready_engine_failed),
    SIGN_IN_NEEDED(R.string.ready_sign_in),
    KEY_NEEDED(R.string.ready_key),
    LAST_FAILED(R.string.ready_last_failed),
    UNTRIED(R.string.ready_untried),
    READY(R.string.ready_ok),
}

/** How the last chat turn or connection test on [route] (`provider/model`) went. */
data class TurnOutcome(
    val route: String,
    val ok: Boolean,
    val error: String? = null,
)

fun routeKey(route: DshRoute): String = "${route.provider}/${route.model}"

/**
 * Engine first (nothing answers without it), then the credential (a DeepSeek account sign-in or a provider key), then
 * what the last attempt on this route did. An account state that could not be read is unknown, not "signed out".
 */
fun modelReadiness(
    engineError: String?,
    account: Boolean,
    signedIn: Boolean?,
    needsKey: Boolean,
    hasKey: Boolean,
    route: String,
    last: TurnOutcome?,
): Readiness =
    when {
        engineError != null -> Readiness.ENGINE_FAILED
        account && signedIn == false -> Readiness.SIGN_IN_NEEDED
        !account && needsKey && !hasKey -> Readiness.KEY_NEEDED
        last?.route == route -> if (last.ok) Readiness.READY else Readiness.LAST_FAILED
        else -> Readiness.UNTRIED
    }

/** No internet outranks everything else: nothing about the engine or the route can be judged offline. */
fun Readiness.unlessOffline(offline: Boolean): Readiness = if (offline) Readiness.OFFLINE else this

private val NETWORK_TEXT =
    Regex(
        "EAI_AGAIN|ENOTFOUND|ENETUNREACH|ECONNREFUSED|ECONNRESET|ETIMEDOUT|EHOSTUNREACH|fetch failed|" +
            "Unable to resolve host|network is unreachable|No address associated with hostname",
        RegexOption.IGNORE_CASE,
    )

/** A lost connection (no signal, DNS down), as an exception or as the engine's error text: not an engine failure. */
fun isNetworkFailure(error: Throwable): Boolean =
    generateSequence(error) { it.cause }.take(MAX_CAUSE_DEPTH).any { e ->
        e is UnknownHostException ||
            e is ConnectException ||
            e is SocketTimeoutException ||
            e is NoRouteToHostException ||
            NETWORK_TEXT.containsMatchIn(e.message.orEmpty())
    }

private const val MAX_CAUSE_DEPTH = 8

/** The setup wizard's model step: a signed-in DeepSeek account, or a provider that has its key (or needs none). */
fun credentialReady(
    account: Boolean,
    signedIn: Boolean?,
    needsKey: Boolean,
    hasKey: Boolean,
): Boolean = if (account) signedIn == true else !needsKey || hasKey

/** What a finished chat turn says about its route; a stopped turn or a legacy engine says nothing. */
fun turnOutcome(
    dsh: Boolean,
    stopped: Boolean,
    isError: Boolean,
    error: String?,
    route: String,
): TurnOutcome? = if (!dsh || stopped) null else TurnOutcome(route, !isError, error.takeIf { isError })

/** DeepSeek's own route signs in with the account unless the user gave it an API key. */
fun usesAccount(
    provider: String,
    hasKey: Boolean,
): Boolean = provider == DshRoute.DEFAULT.provider && !hasKey

/** The last chat turn or connection test, for Settings; in memory only, so a restart starts at "not tried yet". */
class ModelOutcomes {
    private val _last = MutableStateFlow<TurnOutcome?>(null)
    val last: StateFlow<TurnOutcome?> = _last

    fun record(outcome: TurnOutcome?) {
        if (outcome != null) _last.value = outcome
    }
}

/**
 * Why a chat turn must not start (a string resource), or null: no key for a provider that needs one, or the DeepSeek
 * account signed out. An account state that could not be read does not block: the engine's own error is shown then.
 */
fun credentialBlock(
    account: Boolean,
    signedIn: Boolean?,
    needsKey: Boolean,
    hasKey: Boolean,
): Int? =
    when {
        account && signedIn == false -> R.string.chat_need_sign_in
        !account && needsKey && !hasKey -> R.string.chat_need_key
        else -> null
    }
