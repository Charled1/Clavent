package dev.clavent.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Whether the selected model can answer, as Settings says it (OpenCode audit P0.5); [READY] only after a success. */
enum class Readiness(val text: Int) {
    OFFLINE(R.string.ready_offline),
    ENGINE_FAILED(R.string.ready_engine_failed),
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
 * Engine first (nothing answers without it), then the credential (the service's key), then
 * what the last attempt on this route did.
 */
fun modelReadiness(
    works: Boolean,
    needsKey: Boolean,
    hasKey: Boolean,
    route: String,
    last: TurnOutcome?,
): Readiness =
    when {
        !works -> Readiness.ENGINE_FAILED
        needsKey && !hasKey -> Readiness.KEY_NEEDED
        last?.route == route -> if (last.ok) Readiness.READY else Readiness.LAST_FAILED
        else -> Readiness.UNTRIED
    }

/** No internet outranks everything else: nothing about the engine or the route can be judged offline. */
fun Readiness.unlessOffline(offline: Boolean): Readiness = if (offline) Readiness.OFFLINE else this

/** The setup wizard's model step: a service that has its key (or needs none). */
fun credentialReady(
    needsKey: Boolean,
    hasKey: Boolean,
): Boolean = !needsKey || hasKey

/** What a finished chat turn says about its route; a stopped turn says nothing. */
fun turnOutcome(
    dsh: Boolean,
    stopped: Boolean,
    isError: Boolean,
    error: String?,
    route: String,
): TurnOutcome? = if (!dsh || stopped) null else TurnOutcome(route, !isError, error.takeIf { isError })

/** The last chat turn or connection test, for Settings; in memory only, so a restart starts at "not tried yet". */
class ModelOutcomes {
    private val _last = MutableStateFlow<TurnOutcome?>(null)
    val last: StateFlow<TurnOutcome?> = _last

    fun record(outcome: TurnOutcome?) {
        if (outcome != null) _last.value = outcome
    }
}

/** Why a chat turn must not start (a string resource), or null: no key for a service that needs one. */
fun credentialBlock(
    needsKey: Boolean,
    hasKey: Boolean,
): Int? = if (needsKey && !hasKey) R.string.chat_need_key else null
