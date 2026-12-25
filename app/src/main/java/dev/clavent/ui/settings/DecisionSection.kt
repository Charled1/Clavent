package dev.clavent.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import dev.clavent.ClaventApp
import dev.clavent.decision.DecisionConfig
import dev.clavent.decision.DecisionService
import dev.clavent.settings.ProviderSecrets

/** Settings → Models → Decision model (ADR-0037, spec §5.3). Off by default; when off only the master row shows. */
@Composable
fun DecisionSection(app: ClaventApp) {
    val c by app.settings.decision.collectAsState()
    val stats by app.decisions.stats.state.collectAsState()
    val offReason by app.settings.decisionOffReason.collectAsState()

    fun set(f: (DecisionConfig) -> DecisionConfig) = app.settings.setDecision(f(app.settings.decision.value))

    val chatProviders =
        remember {
            app.dshProviders.catalog().definitions().map { p ->
                DecisionChatProviderUi(id = p.id, displayName = p.displayName, models = p.models)
            }
        }
    val keyName = keyName(c.service)
    val hasKey = app.secrets.has(keyName)

    DecisionContent(
        state =
            DecisionUiState(
                config = c,
                offReason = offReason,
                stats = stats,
                hasKey = hasKey,
                chatProviders = chatProviders,
            ),
        actions =
            DecisionActions(
                onSetConfig = { f -> set(f) },
                onSaveKey = { key -> app.secrets.put(keyName, key) },
                onRemoveKey = { app.secrets.put(keyName, null) },
                onProbe = { text -> app.decisions.probe(text) },
                onPickChatModel = { p, m -> set { it.copy(chatProvider = p, chatModel = m) } },
                navPathsContent = { NavPathsRow(app.navPaths) },
            ),
    )
}

private fun keyName(s: DecisionService): String =
    when (s) {
        DecisionService.OPENROUTER -> ProviderSecrets.DECISION_OPENROUTER_KEY
        DecisionService.CUSTOM_SYSTEM_ONE -> ProviderSecrets.DECISION_CUSTOM_KEY
        else -> ProviderSecrets.JEV_KEY
    }
