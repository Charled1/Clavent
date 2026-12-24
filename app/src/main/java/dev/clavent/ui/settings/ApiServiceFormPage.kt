package dev.clavent.ui.settings

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.apivault.AuthStyle
import dev.clavent.apivault.PrefsApiVault
import dev.clavent.apivault.ServiceDefinitions
import dev.clavent.apivault.approvePending
import dev.clavent.apivault.rejectPending
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneyText
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.searchAnchor

/**
 * Settings > API keys > service definition (ADR-0067 §10, Stitch 52): review of an agent proposal
 * ([serviceId] set) or a manual definition ([serviceId] null). The key field is plain remember
 * state — never saveable, never logged — and is cleared right after saving; the definition that
 * gets stored is built by [buildServiceDefinition] and validated by the core. The mockup's
 * per-call-approval and Wi-Fi-only toggles and its "test the connection" action have no core
 * counterpart (no such limits, and a test call would spend credits/count) and are omitted.
 */
@Composable
fun ApiServiceDefinitionPage(
    vault: PrefsApiVault,
    initial: ApiServiceFormState,
    serviceId: String?,
    onFinished: () -> Unit,
) {
    var form by remember(serviceId, initial.isManual) { mutableStateOf(initial) }
    var keyDraft by remember(serviceId) { mutableStateOf("") }
    var invalid by remember(serviceId) { mutableStateOf(false) }
    // The active service this form would overwrite, if any (V-1): a pending review keeps its
    // id, a manual form derives it from the name. Saving a changed address/auth clears its key.
    val savedActive = remember(serviceId, form.name) { vault.service(serviceId ?: slugifyServiceId(form.name)) }
    val addressChanged =
        remember(form, savedActive) { savedActive?.let { addressOrAuthChanged(form, it) } ?: false }

    fun approve() {
        val def = buildServiceDefinition(form, existingId = serviceId).getOrNull()
        val stored =
            when {
                def == null -> false
                serviceId != null -> vault.approvePending(serviceId, def).isSuccess
                else -> vault.saveService(def).isSuccess
            }
        if (!stored || def == null) {
            invalid = true
            return
        }
        if (def.auth !is AuthStyle.None) {
            savedKeyOrNull(keyDraft)?.let { vault.setKey(def.id, it) }
        }
        keyDraft = ""
        onFinished()
    }

    fun reject() {
        if (serviceId != null) vault.rejectPending(serviceId)
        keyDraft = ""
        onFinished()
    }

    ApiServiceDefinitionContent(
        uiState =
            ApiServiceFormUiState(form = form, keyDraft = keyDraft, invalid = invalid, addressChanged = addressChanged),
        actions =
            ApiServiceFormActions(
                onFormChange = {
                    form = it
                    invalid = false
                },
                onKeyChange = { keyDraft = it },
                onReject = ::reject,
                onApprove = ::approve,
            ),
    )
}

/** The stateless definition screen (screenshot-tested): identity, key, endpoints, limits, warning. */
@Composable
internal fun ApiServiceDefinitionContent(
    uiState: ApiServiceFormUiState,
    actions: ApiServiceFormActions,
) {
    val form = uiState.form
    val c = Cp.colors
    Column {
        ApiFormHeader(form.isManual)
        ApiIdentityCard(form, actions.onFormChange)
        if (uiState.addressChanged) {
            Text(
                stringResource(R.string.api_service_address_changed_warning),
                style = MaterialTheme.typography.bodyMedium,
                color = c.warn,
            )
        }
        if (!form.authNone) {
            ApiKeyFormCard(uiState.keyDraft, actions.onKeyChange)
        }
        ApiEndpointsCard(form, actions.onFormChange)
        ApiLimitsCard(form, actions.onFormChange)
        Text(
            stringResource(R.string.api_service_warning),
            Modifier.padding(top = Space.xl).searchAnchor(stringResource(R.string.api_service_warning)),
            style = MaterialTheme.typography.bodyMedium,
            color = c.warn,
        )
        if (uiState.invalid) {
            Text(
                stringResource(R.string.api_service_invalid),
                Modifier.padding(top = Space.sm),
                style = MaterialTheme.typography.bodyMedium,
                color = c.warn,
            )
        }
        CpButton(
            text = stringResource(if (form.isManual) R.string.save else R.string.api_service_approve_save),
            onClick = actions.onApprove,
            modifier = Modifier.fillMaxWidth().padding(top = Space.lg),
        )
        MoneyGo(stringResource(if (form.isManual) R.string.dialog_cancel else R.string.api_service_reject), Modifier, c.labelSecondary, actions.onReject)
    }
}

/** The screen title and its origin line: the agent's proposal, or the manual-add hint. */
@Composable
internal fun ApiFormHeader(isManual: Boolean) {
    MoneyHeadline(stringResource(if (isManual) R.string.rights_manual else R.string.rights_pending))
    if (isManual) MoneyText(stringResource(R.string.api_service_manual_hint))
}

/** Identity card: name, base address, how the key is sent and the auth parameter name. */
@Composable
internal fun ApiIdentityCard(
    form: ApiServiceFormState,
    onFormChange: (ApiServiceFormState) -> Unit,
) {
    PlainSection(stringResource(R.string.api_service_section)) {
        Column(Modifier.padding(top = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            ApiFormField(
                label = stringResource(R.string.api_service_name_label),
                value = form.name,
                onValueChange = { onFormChange(form.copy(name = it)) },
            )
            ApiFormField(
                label = stringResource(R.string.api_service_base_label),
                value = form.baseUrl,
                onValueChange = { onFormChange(form.copy(baseUrl = it)) },
                keyboardType = KeyboardType.Uri,
            )
            Text(
                stringResource(R.string.api_service_auth_label),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelTertiary,
            )
            ApiAuthChoices(form.authIsQuery, form.authNone) { isQuery, none ->
                onFormChange(form.copy(authIsQuery = isQuery, authNone = none))
            }
            if (!form.authNone) {
                ApiFormField(
                    label = stringResource(R.string.api_service_auth_name_label),
                    value = form.authName,
                    onValueChange = { onFormChange(form.copy(authName = it)) },
                )
            } else {
                Text(
                    stringResource(R.string.api_keys_keyless_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = Cp.colors.labelTertiary,
                )
            }
        }
    }
}

/** Key card: the password-masked field and the never-shown-to-the-agent note. */
@Composable
internal fun ApiKeyFormCard(
    keyDraft: String,
    onKeyChange: (String) -> Unit,
) {
    PlainSection(stringResource(R.string.api_service_key_section)) {
        Column(Modifier.padding(top = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            OutlinedTextField(
                value = keyDraft,
                onValueChange = onKeyChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(R.string.api_keys_key_label)) },
                visualTransformation = PasswordVisualTransformation(),
            )
            MoneyNote(stringResource(R.string.api_keys_key_note))
        }
    }
}

/** Endpoints card: one row per declared endpoint, add/remove on the manual form. */
@Composable
internal fun ApiEndpointsCard(
    form: ApiServiceFormState,
    onFormChange: (ApiServiceFormState) -> Unit,
) {
    PlainSection(stringResource(R.string.api_service_endpoints_header)) {
        Column(Modifier.padding(top = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            form.endpoints.forEachIndexed { index, endpoint ->
                ApiEndpointRow(
                    endpoint = endpoint,
                    editable = form.isManual,
                    onChange = { updated ->
                        val rows = form.endpoints.mapIndexed { i, row -> if (i == index) updated else row }
                        onFormChange(form.copy(endpoints = rows))
                    },
                    onRemove = {
                        val rows = form.endpoints.filterIndexed { i, _ -> i != index }
                        onFormChange(form.copy(endpoints = rows))
                    },
                )
            }
            if (form.isManual) {
                MoneyGo(stringResource(R.string.api_service_add_endpoint), Modifier) {
                    onFormChange(form.copy(endpoints = form.endpoints + ApiEndpointFormState()))
                }
            }
            ApiResponseFields(form, onFormChange)
        }
    }
}

/** One endpoint row: read-only (review) or editable fields (manual), with its declared params. */
@Composable
internal fun ApiEndpointRow(
    endpoint: ApiEndpointFormState,
    editable: Boolean,
    onChange: (ApiEndpointFormState) -> Unit,
    onRemove: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = Space.sm),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        ApiEndpointHeaderRow(endpoint, editable, onChange, onRemove)
        if (editable) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                ApiFormField(
                    label = stringResource(R.string.api_service_endpoint_name),
                    value = endpoint.name,
                    onValueChange = { onChange(endpoint.copy(name = it)) },
                )
                ApiFormField(
                    label = stringResource(R.string.api_service_endpoint_path),
                    value = endpoint.path,
                    onValueChange = { onChange(endpoint.copy(path = it)) },
                )
                ApiFormField(
                    label = stringResource(R.string.api_service_endpoint_query),
                    value = endpoint.queryText,
                    onValueChange = { onChange(endpoint.copy(queryText = it)) },
                )
            }
        } else if (endpoint.expanded) {
            ApiEndpointParams(endpoint)
        }
    }
}

/** The endpoint row's first line: method pill, path, expand chevron (review) or remove (manual). */
@Composable
internal fun ApiEndpointHeaderRow(
    endpoint: ApiEndpointFormState,
    editable: Boolean,
    onChange: (ApiEndpointFormState) -> Unit,
    onRemove: () -> Unit,
) {
    val c = Cp.colors
    val rowModifier =
        if (editable) {
            Modifier.fillMaxWidth()
        } else {
            Modifier.fillMaxWidth().clickable(role = Role.Button) {
                onChange(endpoint.copy(expanded = !endpoint.expanded))
            }
        }
    Row(
        rowModifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Text(endpoint.method, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace), color = c.labelTertiary)
        Text(
            endpoint.path.ifBlank { endpoint.name },
            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            color = c.labelPrimary,
            modifier = Modifier.weight(1f),
        )
        if (editable) {
            val deleteLabel = stringResource(R.string.api_keys_delete)
            MoneyGo(deleteLabel, color = c.error, onClick = onRemove)
        } else {
            Icon(
                CpIcons.ChevronDown,
                null,
                Modifier.size(18.dp).rotate(if (endpoint.expanded) 180f else 0f),
                tint = c.labelTertiary,
            )
        }
    }
}

/** Response-shape fields: editable text fields on the manual form, read-only lines on review. */
@Composable
internal fun ApiResponseFields(
    form: ApiServiceFormState,
    onFormChange: (ApiServiceFormState) -> Unit,
) {
    val success =
        Triple(R.string.api_service_resp_success, form.responseSuccess) { value: String ->
            form.copy(responseSuccess = value)
        }
    val credits =
        Triple(R.string.api_service_resp_credits, form.responseCredits) { value: String ->
            form.copy(responseCredits = value)
        }
    val data =
        Triple(R.string.api_service_resp_data, form.responseData) { value: String ->
            form.copy(responseData = value)
        }
    val responseFields = listOf(success, credits, data)
    if (!form.isManual && responseFields.all { it.second.isBlank() }) return
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Text(
            stringResource(R.string.api_service_response_shape),
            style = MaterialTheme.typography.labelMedium,
            color = Cp.colors.labelSecondary,
        )
        responseFields.forEach { (labelRes, value, update) ->
            if (form.isManual) {
                ApiFormField(
                    label = stringResource(labelRes),
                    value = value,
                    onValueChange = { onFormChange(update(it)) },
                )
            } else if (value.isNotBlank()) {
                Text(
                    "${stringResource(labelRes)}: $value",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = Cp.colors.labelSecondary,
                )
            }
        }
    }
}

/** Limits card: the daily-requests stepper, clamped to the core's 1..1000 range. */
@Composable
internal fun ApiLimitsCard(
    form: ApiServiceFormState,
    onFormChange: (ApiServiceFormState) -> Unit,
) {
    val c = Cp.colors
    PlainSection(stringResource(R.string.api_service_limits_header)) {
        Column(Modifier.padding(top = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    stringResource(R.string.api_service_daily_label),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyLarge,
                    color = c.labelPrimary,
                )
                Row(
                    Modifier.padding(Space.xxs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ApiStepperButton(
                        symbol = "−",
                        enabled = form.dailyRequests > ServiceDefinitions.MIN_DAILY_REQUESTS,
                    ) {
                        onFormChange(form.copy(dailyRequests = clampDailyRequests(form.dailyRequests - 1)))
                    }
                    Text(
                        form.dailyRequests.toString(),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = c.labelPrimary,
                        modifier = Modifier.widthIn(min = Space.xl).padding(horizontal = Space.xs),
                    )
                    ApiStepperButton(
                        symbol = "+",
                        enabled = form.dailyRequests < ServiceDefinitions.MAX_DAILY_REQUESTS,
                    ) {
                        onFormChange(form.copy(dailyRequests = clampDailyRequests(form.dailyRequests + 1)))
                    }
                }
            }
        }
    }
}
