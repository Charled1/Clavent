package dev.clavent.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.brain.BrainNative
import dev.clavent.chat.AndroidNetworkProbe
import dev.clavent.engine.DshRoute
import dev.clavent.engine.ModelVision
import dev.clavent.engine.Readiness
import dev.clavent.engine.modelReadiness
import dev.clavent.engine.routeKey
import dev.clavent.engine.unlessOffline
import dev.clavent.ui.theme.Cp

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
    val online by produceState(true, resumed) { value = AndroidNetworkProbe(app).isOnline() }
    val hasKey = app.dshProviders.hasKey(provider)
    val needsKey = app.dshProviders.catalog().definitions().firstOrNull { it.id == provider }?.requiresKey ?: true
    val state =
        modelReadiness(
            works = BrainNative.available,
            needsKey = needsKey,
            hasKey = hasKey,
            route = routeKey(DshRoute(provider, model, effort)),
            last = last,
        ).unlessOffline(!online)
    val detail =
        when {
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
}

internal fun readinessMessage(
    state: Readiness,
    listed: Boolean,
): Int = if (state == Readiness.UNTRIED && listed) R.string.model_listed else state.text

private const val DETAIL_MAX = 160
