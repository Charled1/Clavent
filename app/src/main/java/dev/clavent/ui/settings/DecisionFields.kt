package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import dev.clavent.R
import dev.clavent.budget.ui.MoneyChoice
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.decision.DecisionConfig
import dev.clavent.decision.DecisionRules
import dev.clavent.decision.DecisionService
import dev.clavent.decision.DecisionStats
import dev.clavent.decision.OPENROUTER_MODEL
import dev.clavent.decision.TYPESAFE_MODEL
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import dev.clavent.proactive.R as PR

/** How the model has been answering since the app started. */
@Composable
internal fun DecisionLive(stats: DecisionStats.Snapshot) {
    val failing = stats.total > 0 && stats.answered == 0
    val avg = stats.avgMs
    Text(
        when {
            stats.total == 0 -> stringResource(R.string.decision_live_idle)
            failing -> stringResource(R.string.decision_live_failing)
            avg == null -> stringResource(R.string.decision_live_working)
            else -> stringResource(R.string.decision_live_working_ms, avg.toInt())
        },
        Modifier.padding(top = Space.sm),
        style = MaterialTheme.typography.bodyLarge,
        color = if (failing) Cp.colors.warn else Cp.colors.labelSecondary,
    )
}

/** The counts since the app started, and the last few decisions behind one line. */
@Composable
internal fun ColumnScope.DecisionNumbers(stats: DecisionStats.Snapshot) {
    if (stats.total == 0) return
    PlainSection(stringResource(R.string.decision_since)) {
        MoneyChoice(stringResource(R.string.decision_stat_decisions), stats.total.toString())
        MoneyChoice(stringResource(R.string.decision_stat_answered), stats.answered.toString())
        MoneyChoice(stringResource(R.string.decision_stat_misses), (stats.timeouts + stats.failed).toString())
        MoneyChoice(stringResource(R.string.decision_stat_recoveries), stats.chatOnlyOverridden.toString())
        if (stats.last.isNotEmpty()) {
            Column(Modifier.padding(top = Space.sm)) {
                DiagFold(stringResource(R.string.decision_recent), null, last = true) { RecentDecisions(stats.last) }
            }
        }
    }
}

@Composable
internal fun CustomUrl(
    c: DecisionConfig,
    actions: DecisionActions,
) {
    var url by remember(c.customUrl) { mutableStateOf(c.customUrl) }
    OutlinedTextField(
        url,
        { url = it.trim() },
        Modifier.fillMaxWidth().padding(vertical = Space.sm),
        label = { Text(stringResource(R.string.decision_url)) },
        singleLine = true,
    )
    if (url != c.customUrl) DiagGo(stringResource(R.string.save), onClick = { actions.onSetConfig { it.copy(customUrl = url) } })
}

/** The service's own model or one the user names. */
@Composable
internal fun ModelPicker(
    c: DecisionConfig,
    actions: DecisionActions,
) {
    val defaultModel = if (c.service == DecisionService.OPENROUTER) OPENROUTER_MODEL else TYPESAFE_MODEL
    var model by remember(c.service) { mutableStateOf(c.systemOneModel) }
    var custom by remember(c.service) { mutableStateOf(c.systemOneModel.isNotBlank()) }
    PlainPick(
        stringResource(R.string.decision_which),
        listOf(stringResource(R.string.decision_model_default), stringResource(R.string.decision_model_custom)),
        if (custom) 1 else 0,
        detail = c.systemOneModel.ifBlank { defaultModel },
    ) { pick ->
        custom = pick == 1
        if (!custom) {
            model = ""
            if (c.systemOneModel.isNotBlank()) actions.onSetConfig { it.copy(systemOneModel = "") }
        }
    }
    if (custom) {
        OutlinedTextField(
            model,
            { model = it.trim() },
            Modifier.fillMaxWidth().padding(vertical = Space.sm),
            label = { Text(stringResource(R.string.decision_model)) },
            singleLine = true,
        )
        if (model != c.systemOneModel) {
            DiagGo(stringResource(R.string.save), onClick = { actions.onSetConfig { it.copy(systemOneModel = model) } })
        }
    }
}

@Composable
internal fun KeyField(
    hasKey: Boolean,
    onSave: (String) -> Unit,
    onRemove: () -> Unit,
) {
    var saved by remember(hasKey) { mutableStateOf(hasKey) }
    var key by remember(hasKey) { mutableStateOf("") }
    var justSaved by remember(hasKey) { mutableStateOf(false) }

    fun save() {
        if (key.isEmpty()) return
        onSave(key)
        key = ""
        saved = true
        justSaved = true
    }
    OutlinedTextField(
        key,
        {
            key = it.trim()
            justSaved = false
        },
        Modifier.fillMaxWidth().padding(top = Space.md),
        label = { Text(stringResource(R.string.decision_key)) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { save() }),
    )
    if (saved) MoneyNote(stringResource(if (justSaved) R.string.decision_key_saved_now else R.string.dsh_key_saved))
    Row(Modifier.padding(top = Space.md), verticalAlignment = Alignment.CenterVertically) {
        CpButton(stringResource(R.string.save), onClick = { save() }, enabled = key.isNotEmpty())
        if (saved) {
            MoneyGo(stringResource(R.string.decision_key_remove), color = Cp.colors.error) {
                onRemove()
                saved = false
                justSaved = false
            }
        }
    }
}

/** One of the chat services the user already has, and one of its models. */
@Composable
internal fun ChatModelPicker(
    providers: List<DecisionChatProviderUi>,
    c: DecisionConfig,
    onPick: (provider: String, model: String) -> Unit,
) {
    val at = providers.indexOfFirst { it.id == c.chatProvider }
    val none = stringResource(R.string.decision_not_chosen)
    PlainPick(stringResource(R.string.decision_service), providers.map { it.displayName }, at, detail = none.takeIf { at < 0 }) { i ->
        providers[i].models.firstOrNull()?.let { onPick(providers[i].id, it) }
    }
    val provider = providers.getOrNull(at) ?: return
    val chosen = provider.models.indexOf(c.chatModel)
    PlainPick(stringResource(R.string.decision_which), provider.models, chosen, detail = none.takeIf { chosen < 0 }) { i ->
        onPick(provider.id, provider.models[i])
    }
}

@Composable
internal fun TryBox(onProbe: suspend (String) -> Double?) {
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<Double?, Long>?>(null) }
    OutlinedTextField(
        text,
        { text = it },
        Modifier.fillMaxWidth(),
        placeholder = { Text(stringResource(R.string.decision_try_hint)) },
        singleLine = true,
    )
    result?.let { (p, ms) -> TryAnswer(p, ms) }
    DiagGo(
        stringResource(R.string.decision_try_go),
        enabled = !running && text.isNotBlank(),
        onClick = {
            running = true
            scope.launch {
                val started = System.currentTimeMillis()
                val p = onProbe(text.trim())
                result = p to (System.currentTimeMillis() - started)
                running = false
            }
        },
    )
}

@Composable
private fun TryAnswer(
    p: Double?,
    ms: Long,
) {
    val answer =
        if (p == null) {
            stringResource(R.string.decision_try_fail)
        } else {
            val job = (p * PERCENT).toInt()
            stringResource(if (DecisionRules.chatOnly(p)) R.string.decision_try_chat else R.string.decision_try_job, job, ms.toInt())
        }
    Text(
        answer,
        Modifier.padding(top = Space.sm),
        style = MaterialTheme.typography.bodyMedium,
        color = if (p == null) Cp.colors.warn else Cp.colors.labelPrimary,
    )
}

@Composable
private fun RecentDecisions(last: List<DecisionStats.Entry>) {
    val fmt = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
    last.forEachIndexed { index, e ->
        val kind =
            when (e.kind) {
                DecisionStats.Kind.SCREEN -> R.string.decision_kind_screen
                DecisionStats.Kind.TAP -> R.string.decision_kind_tap
                DecisionStats.Kind.PROACTIVE -> PR.string.proactive_title
                DecisionStats.Kind.TURN -> R.string.decision_kind_turn
                DecisionStats.Kind.PROBE -> R.string.decision_try
                DecisionStats.Kind.PREVIEW -> R.string.decision_kind_preview
            }
        val outcome =
            when (e.outcome) {
                DecisionStats.Outcome.ANSWERED -> R.string.decision_outcome_ok
                DecisionStats.Outcome.TIMEOUT -> R.string.decision_outcome_timeout
                DecisionStats.Outcome.FAILED -> R.string.decision_outcome_failed
            }
        MoneyLine(stringResource(kind), stringResource(outcome, fmt.format(Date(e.at)), e.ms.toInt()), last = index == last.lastIndex)
    }
}

private const val PERCENT = 100
