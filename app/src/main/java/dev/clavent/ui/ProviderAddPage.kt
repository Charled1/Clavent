package dev.clavent.ui

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.clavent.R
import dev.clavent.engine.ModelCheckFailure
import dev.clavent.engine.ModelCheckResult
import dev.clavent.engine.ProviderDraft
import dev.clavent.engine.ProviderSpec
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpFilterChip
import dev.clavent.ui.theme.CpSwitch
import dev.clavent.voice.speechPresets
import kotlinx.coroutines.launch

/** What a failed check tells the user: the kind, plus the status code and the provider's own reason when known. */
internal fun modelFailureText(
    context: Context,
    failed: ModelCheckResult.Failed,
): String {
    if (failed.kind == ModelCheckFailure.REDIRECT) {
        return failed.detail?.let { context.getString(R.string.model_error_redirect_to, it) }
            ?: context.getString(R.string.model_error_redirect)
    }
    val label =
        context.getString(
            when (failed.kind) {
                ModelCheckFailure.AUTH -> R.string.model_error_auth
                ModelCheckFailure.NETWORK -> R.string.model_error_network
                ModelCheckFailure.INVALID_RESPONSE -> R.string.model_error_invalid
                else -> R.string.model_error_http
            },
        )
    val code = failed.code ?: return label
    return failed.detail?.let { context.getString(R.string.model_error_code_reason, label, code, it) }
        ?: context.getString(R.string.model_error_code, label, code)
}

/**
 * Full-screen add-provider page: address and key first, then the fetched models to pick from; name, id and API format
 * fill themselves from the address and sit under "Advanced".
 */
@Composable
internal fun ProviderAddPage(
    takenIds: Set<String>,
    onDismiss: () -> Unit,
    fetchModels: suspend (ProviderSpec, String?) -> ModelCheckResult,
    onSave: (ProviderSpec, String?) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = Cp.colors
    var url by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var nameEdited by remember { mutableStateOf(false) }
    var id by remember { mutableStateOf("") }
    var idEdited by remember { mutableStateOf(false) }
    var api by remember { mutableStateOf(ProviderSpec.API_CHAT) }
    var apiEdited by remember { mutableStateOf(false) }
    var vision by remember { mutableStateOf(false) }
    var requiresKey by remember { mutableStateOf(true) }
    var requiresKeyEdited by remember { mutableStateOf(false) }
    var offered by remember { mutableStateOf(emptyList<String>()) }
    var chosen by remember { mutableStateOf(emptySet<String>()) }
    var manual by remember { mutableStateOf("") }
    var advanced by remember { mutableStateOf(false) }
    var fetching by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }

    val cleanUrl = ProviderDraft.cleanUrl(url)
    val shownName = if (nameEdited) name else ProviderDraft.suggestName(cleanUrl).orEmpty()
    val shownId = if (idEdited) id else ProviderDraft.suggestId(shownName, takenIds)
    val shownApi = if (apiEdited) api else ProviderDraft.suggestApi(cleanUrl)
    // G1/D4: whether a key is required follows the endpoint (or the user's Advanced
    // choice), never whether a key happens to be typed right now.
    val shownRequiresKey = if (requiresKeyEdited) requiresKey else ProviderDraft.suggestRequiresKey(cleanUrl)
    val models = offered.filter { it in chosen }
    var metadata by remember(cleanUrl, shownApi) { mutableStateOf(emptyMap<String, Boolean>()) }
    val spec = ProviderSpec(shownId, shownName.trim(), cleanUrl, shownApi, models, shownRequiresKey, vision, metadata)
    val urlValid = spec.copy(models = listOf("x"), displayName = "x", id = "x").isValid()
    val problem =
        when {
            !urlValid -> R.string.provider_need_url
            models.isEmpty() -> R.string.provider_need_models
            shownName.isBlank() -> R.string.provider_need_name
            !spec.isValid() || shownId in takenIds -> R.string.dsh_provider_invalid
            else -> null
        }

    fun fetch() {
        fetching = true
        status = null
        scope.launch {
            when (val result = fetchModels(spec.copy(models = listOf("pending")), key.ifBlank { null })) {
                is ModelCheckResult.Fetched -> {
                    metadata = result.visionByModel
                    offered = (offered + result.models).distinct()
                    chosen = chosen + result.models
                    statusError = false
                    status = context.resources.getQuantityString(R.plurals.models_found, result.models.size, result.models.size)
                }
                is ModelCheckResult.Failed -> {
                    statusError = true
                    status = modelFailureText(context, result)
                }
                is ModelCheckResult.Tested -> Unit
            }
            fetching = false
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_cancel)) }
                    Text(
                        stringResource(R.string.dsh_add_provider),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        color = c.labelPrimary,
                    )
                    TextButton(enabled = problem == null, onClick = { onSave(spec, key.ifBlank { null }) }) {
                        Text(stringResource(R.string.save))
                    }
                }
                HorizontalDivider()
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(stringResource(R.string.provider_page_connection), style = MaterialTheme.typography.titleSmall, color = c.labelSecondary)
                    OutlinedTextField(
                        url,
                        { url = it },
                        Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.dsh_provider_url)) },
                        supportingText = { Text(stringResource(R.string.provider_url_example)) },
                        singleLine = true,
                        isError = url.isNotBlank() && !urlValid,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    )
                    OutlinedTextField(
                        key,
                        { key = it.trim() },
                        Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.dsh_provider_key_optional)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                    )
                    CpButton(
                        stringResource(if (fetching) R.string.model_fetching else R.string.model_fetch),
                        onClick = ::fetch,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = urlValid,
                        busy = fetching,
                    )
                    status?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = if (statusError) c.error else c.labelSecondary)
                    }

                    HorizontalDivider()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.provider_models_title), style = MaterialTheme.typography.titleSmall, color = c.labelSecondary)
                            Text(
                                if (offered.isEmpty()) {
                                    stringResource(R.string.provider_models_hint)
                                } else {
                                    stringResource(R.string.provider_models_found, models.size, offered.size)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = c.labelTertiary,
                            )
                        }
                        if (offered.isNotEmpty()) {
                            TextButton(onClick = { chosen = if (models.size == offered.size) emptySet() else offered.toSet() }) {
                                Text(stringResource(if (models.size == offered.size) R.string.provider_select_none else R.string.provider_select_all))
                            }
                        }
                    }
                    val voices = speechPresets(cleanUrl)
                    if (voices.any { it !in offered }) {
                        TextButton(onClick = {
                            offered = (offered + voices).distinct()
                            chosen = chosen + voices
                        }) {
                            Text(stringResource(R.string.voice_add_presets))
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        offered.forEach { m ->
                            CpFilterChip(
                                selected = m in chosen,
                                onClick = { chosen = if (m in chosen) chosen - m else chosen + m },
                                label = m,
                                multi = true,
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            manual,
                            { manual = it.trim() },
                            Modifier.weight(1f),
                            label = { Text(stringResource(R.string.provider_model_manual)) },
                            supportingText = { Text(stringResource(R.string.voice_pcm_hint)) },
                            singleLine = true,
                        )
                        CpButton(
                            stringResource(R.string.provider_model_add),
                            onClick = {
                                offered = (offered + manual).distinct()
                                chosen = chosen + manual
                                manual = ""
                            },
                            enabled = manual.isNotBlank(),
                            primary = false,
                        )
                    }

                    HorizontalDivider()
                    OutlinedTextField(
                        shownName,
                        {
                            nameEdited = true
                            name = it
                        },
                        Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.dsh_provider_name)) },
                        singleLine = true,
                    )
                    Row(
                        Modifier.fillMaxWidth().clickable { advanced = !advanced }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.provider_advanced), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = c.labelSecondary)
                        Text(if (advanced) "−" else "+", style = MaterialTheme.typography.titleMedium, color = c.labelSecondary)
                    }
                    AnimatedVisibility(advanced) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedTextField(
                                shownId,
                                {
                                    idEdited = true
                                    id = it.lowercase()
                                },
                                Modifier.fillMaxWidth(),
                                label = { Text(stringResource(R.string.dsh_provider_id)) },
                                singleLine = true,
                                isError = shownId in takenIds || !ProviderSpec.ID.matches(shownId),
                            )
                            Text(stringResource(R.string.dsh_provider_api), style = MaterialTheme.typography.bodyMedium, color = c.labelPrimary)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(
                                    ProviderSpec.API_CHAT to R.string.provider_api_chat,
                                    ProviderSpec.API_RESPONSES to R.string.provider_api_responses,
                                    ProviderSpec.API_ANTHROPIC to R.string.provider_api_anthropic,
                                ).forEach { (format, label) ->
                                    CpFilterChip(
                                        selected = shownApi == format,
                                        onClick = {
                                            apiEdited = true
                                            api = format
                                        },
                                        label = stringResource(label),
                                    )
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.dsh_vision), Modifier.weight(1f), color = c.labelPrimary)
                                CpSwitch(checked = vision, onCheckedChange = { vision = it })
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.dsh_provider_requires_key), Modifier.weight(1f), color = c.labelPrimary)
                                CpSwitch(
                                    checked = shownRequiresKey,
                                    onCheckedChange = {
                                        requiresKeyEdited = true
                                        requiresKey = it
                                    },
                                )
                            }
                        }
                    }
                    problem?.takeIf { url.isNotBlank() }?.let {
                        Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = c.error)
                    }
                }
            }
        }
    }
}
