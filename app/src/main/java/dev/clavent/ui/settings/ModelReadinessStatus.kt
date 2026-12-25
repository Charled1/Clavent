package dev.clavent.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.diag.DiagLog
import dev.clavent.engine.DshRoute
import dev.clavent.engine.EngineInstallError
import dev.clavent.engine.ModelVision
import dev.clavent.engine.Readiness
import dev.clavent.engine.isNetworkFailure
import dev.clavent.engine.modelReadiness
import dev.clavent.engine.routeKey
import dev.clavent.engine.unlessOffline
import dev.clavent.engine.usesAccount
import dev.clavent.ui.theme.Cp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonPrimitive

/** The engine and the DeepSeek account as one probe: the account call starts the engine, so its failure is the engine's. */
data class EngineProbe(
    val engineError: String?,
    val signedIn: Boolean?,
    val offline: Boolean = false,
)

/** Failure marker only (never shown): the real error goes to [DiagLog] and Diagnostics. */
private const val ENGINE_FAILED_MARKER = "engine-start-failed"

suspend fun probeEngine(app: ClaventApp): EngineProbe =
    // The account call starts the engine (a blocking start): always off the caller's thread.
    withContext(Dispatchers.IO) {
        runCatching { app.dshEngine.client().accountState() }.fold(
            { EngineProbe(null, it["status"]?.jsonPrimitive?.content == "credential-stored") },
            { e ->
                DiagLog.error("model-readiness", "engine probe failed", e)
                if (isNetworkFailure(e)) {
                    return@withContext EngineProbe(null, null, offline = true)
                }
                val shown = e.message?.takeIf { EngineInstallError.textRes(it) != null }
                EngineProbe(shown ?: ENGINE_FAILED_MARKER, null)
            },
        )
    }

/** The friendly install-error line for an engine failure, or null: raw exception text never reaches the UI. */
internal fun engineFailedDetailRes(engineError: String?): Int? = EngineInstallError.textRes(engineError)

/** Settings › Models status line (OpenCode audit P0.5): "ready" only after this route has answered. */
@Composable
fun ModelReadinessStatus(
    app: ClaventApp,
    resumed: Int,
) {
    val provider by app.settings.dshProvider.collectAsState()
    val model by app.settings.dshModel.collectAsState()
    val effort by app.settings.dshEffort.collectAsState()
    val fetched by app.dshProviders.modelOverrides.collectAsState()
    val custom by app.dshProviders.custom.collectAsState()
    val last by app.modelOutcomes.last.collectAsState()
    var again by androidx.compose.runtime.remember { mutableIntStateOf(0) }
    val probe by produceState<EngineProbe?>(null, resumed, provider, again) { value = probeEngine(app) }
    val current = probe
    if (current == null) return
    val hasKey = app.dshProviders.hasKey(provider)
    val needsKey = app.dshProviders.catalog().definitions().firstOrNull { it.id == provider }?.requiresKey ?: true
    val state =
        modelReadiness(
            engineError = current.engineError,
            account = usesAccount(provider, hasKey),
            signedIn = current.signedIn,
            needsKey = needsKey,
            hasKey = hasKey,
            route = routeKey(DshRoute(provider, model, effort)),
            last = last,
        ).unlessOffline(current.offline)
    val tripped = app.dshEngine.crashGuard.isTripped()
    val detail =
        when {
            // P0-08: while the crash-loop guard blocks starts, say so plainly instead of the raw exception.
            tripped -> stringResource(R.string.engine_crash_loop_blocked)
            state == Readiness.LAST_FAILED && ModelVision.rejected(last?.error) ->
                stringResource(R.string.live_vision_refused)
            state == Readiness.LAST_FAILED -> last?.error
            else -> null
        }.orEmpty().take(DETAIL_MAX)
    // Custom lists can include manual entries. Listing alone never proves a reply.
    val listed = model in (fetched[provider] ?: custom.firstOrNull { it.id == provider }?.models.orEmpty())
    // What works takes no room (maketler-13): the line is there only when the model cannot answer or was never heard.
    if (state != Readiness.READY && !(state == Readiness.UNTRIED && listed)) {
        Text(
            stringResource(readinessMessage(state, listed), detail.ifEmpty { "—" }),
            style = MaterialTheme.typography.titleSmall,
            color = if (state == Readiness.UNTRIED) Cp.colors.labelPrimary else Cp.colors.error,
        )
    }
    // E7: an install failure keeps its plain wording; every other failure shows only the generic line above.
    if (state == Readiness.ENGINE_FAILED) {
        engineFailedDetailRes(current.engineError)?.let { res ->
            Text(
                stringResource(res),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.error,
            )
        }
    }
    engineCrashLoopPanel(app) { again++ }
    if (state == Readiness.ENGINE_FAILED) RepairEngineButton(app) { again++ }
}

internal fun readinessMessage(
    state: Readiness,
    listed: Boolean,
): Int = if (state == Readiness.UNTRIED && listed) R.string.model_listed else state.text

private const val DETAIL_MAX = 160
