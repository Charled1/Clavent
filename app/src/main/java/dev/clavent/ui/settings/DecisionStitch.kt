package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.decision.DecisionConfig
import dev.clavent.decision.DecisionHub
import dev.clavent.decision.DecisionService
import dev.clavent.decision.DecisionStats
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.WordChoices

/** Display state for the decision model page. */
internal data class DecisionUiState(
    val config: DecisionConfig,
    val offReason: String?,
    val stats: DecisionStats.Snapshot,
    val hasKey: Boolean,
    val chatProviders: List<DecisionChatProviderUi>,
)

internal data class DecisionChatProviderUi(
    val id: String,
    val displayName: String,
    val models: List<String>,
)

/** Callbacks for the decision model page. */
internal data class DecisionActions(
    val onSetConfig: ((DecisionConfig) -> DecisionConfig) -> Unit,
    val onSaveKey: (String) -> Unit,
    val onRemoveKey: () -> Unit,
    val onProbe: suspend (String) -> Double?,
    val onPickChatModel: (provider: String, model: String) -> Unit,
    val navPathsContent: @Composable () -> Unit,
)

/** The words of the opening sentence that can be changed. */
private enum class DecisionWord { WHO, SERVICE }

/** Each service: its name inside the sentence and its name among the choices. */
private val SERVICES =
    listOf(
        Triple(DecisionService.TYPESAFE, R.string.decision_via_typesafe, R.string.decision_service_typesafe),
        Triple(DecisionService.OPENROUTER, R.string.decision_via_openrouter, R.string.decision_service_openrouter),
        Triple(DecisionService.CUSTOM_SYSTEM_ONE, R.string.decision_via_custom, R.string.decision_service_custom),
        Triple(DecisionService.CHAT_MODEL, R.string.decision_via_chat, R.string.decision_service_chat),
    )

/**
 * Decision model: who decides and through which service in one sentence, how that has gone, what it decides, its model
 * and key, a line to try it on. Stateless — [DecisionSection] owns the store and the probe.
 */
@Composable
internal fun DecisionContent(
    state: DecisionUiState,
    actions: DecisionActions,
) {
    val c = state.config
    Column {
        DecisionOpening(c, actions)
        if (!c.enabled) {
            state.offReason?.let {
                Text(
                    stringResource(R.string.decision_auto_off, DecisionHub.UNREACHABLE_AFTER, it),
                    Modifier.padding(top = Space.sm),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Cp.colors.warn,
                )
            }
            return
        }
        DecisionLive(state.stats)
        DecisionToggles(c, actions)
        DecisionModel(c, state, actions)
        PlainSection(stringResource(R.string.decision_try)) { TryBox(actions.onProbe) }
        DecisionNumbers(state.stats)
        MoneyNote(stringResource(R.string.decision_info_unsure), Modifier.padding(vertical = Space.md))
    }
}

@Composable
private fun DecisionOpening(
    c: DecisionConfig,
    actions: DecisionActions,
) {
    var open by remember { mutableStateOf<DecisionWord?>(null) }

    fun toggle(word: DecisionWord) {
        open = if (open == word) null else word
    }
    val who =
        if (c.enabled) {
            said(stringResource(R.string.decision_said_on), stringResource(R.string.decision_word_model)) { toggle(DecisionWord.WHO) }
        } else {
            said(stringResource(R.string.decision_said_off), stringResource(R.string.decision_word_rules)) { toggle(DecisionWord.WHO) }
        }
    val service = SERVICES.indexOfFirst { it.first == c.service }
    val through =
        said(stringResource(R.string.decision_said_via), stringResource(SERVICES[service].second)) { toggle(DecisionWord.SERVICE) }
    PageSaid(if (c.enabled) listOf(who, through) else listOf(who))
    val below = Modifier.padding(start = Space.lg)
    when (open) {
        DecisionWord.WHO ->
            WordChoices(
                listOf(stringResource(R.string.decision_pick_rules), stringResource(R.string.decision_pick_model)),
                if (c.enabled) 1 else 0,
                below,
            ) { pick ->
                open = null
                if ((pick == 1) != c.enabled) actions.onSetConfig { applyMasterToggle(it, pick == 1) }
            }
        DecisionWord.SERVICE ->
            WordChoices(SERVICES.map { stringResource(it.third) }, service, below) { pick ->
                open = null
                actions.onSetConfig { it.copy(service = SERVICES[pick].first) }
            }
        null -> Unit
    }
}

internal fun applyMasterToggle(
    config: DecisionConfig,
    on: Boolean,
): DecisionConfig =
    if (on) {
        config.copy(
            enabled = true,
            filter = true,
            screenState = true,
            describedTap = true,
            intent = true,
            routes = true,
        )
    } else {
        config.copy(enabled = false)
    }

@Composable
private fun DecisionToggles(
    c: DecisionConfig,
    actions: DecisionActions,
) {
    PlainSection(stringResource(R.string.decision_section_decides)) {
        PlainSwitch(stringResource(R.string.decision_filter), stringResource(R.string.decision_filter_desc), c.filter) { v ->
            actions.onSetConfig { it.copy(filter = v) }
        }
        PlainSwitch(stringResource(R.string.decision_state), stringResource(R.string.decision_state_desc), c.screenState) { v ->
            actions.onSetConfig { it.copy(screenState = v) }
        }
        PlainSwitch(stringResource(R.string.decision_tap), stringResource(R.string.decision_tap_desc), c.describedTap) { v ->
            actions.onSetConfig { it.copy(describedTap = v) }
        }
        PlainSwitch(stringResource(R.string.decision_intent), stringResource(R.string.decision_intent_desc), c.intent) { v ->
            actions.onSetConfig { it.copy(intent = v) }
        }
        PlainSwitch(stringResource(R.string.nav_routes), stringResource(R.string.nav_routes_desc), c.routes) { v ->
            actions.onSetConfig { it.copy(routes = v) }
        }
        PlainSwitch(stringResource(R.string.decision_chain), stringResource(R.string.decision_chain_desc), c.chain, last = true) { v ->
            actions.onSetConfig { it.copy(chain = v) }
        }
        if (c.routes) actions.navPathsContent()
    }
}

@Composable
private fun DecisionModel(
    c: DecisionConfig,
    state: DecisionUiState,
    actions: DecisionActions,
) {
    PlainSection(stringResource(R.string.decision_model)) {
        if (c.service == DecisionService.CHAT_MODEL) {
            ChatModelPicker(state.chatProviders, c, actions.onPickChatModel)
        } else {
            if (c.service == DecisionService.CUSTOM_SYSTEM_ONE) CustomUrl(c, actions)
            ModelPicker(c, actions)
            KeyField(state.hasKey, actions.onSaveKey, actions.onRemoveKey)
        }
    }
}
