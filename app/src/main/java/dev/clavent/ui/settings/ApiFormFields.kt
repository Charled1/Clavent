package dev.clavent.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import dev.clavent.R
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.WordChoices

/** Query-parameter / header / no-key segmented choice (Stitch 52), mirroring the approval segmented control. */
@Composable
internal fun ApiAuthChoices(
    authIsQuery: Boolean,
    authNone: Boolean = false,
    onPick: (Boolean, Boolean) -> Unit,
) {
    val options =
        listOf(
            Triple(true, false, stringResource(R.string.api_service_auth_query)),
            Triple(false, false, stringResource(R.string.api_service_auth_header)),
            Triple(false, true, stringResource(R.string.api_service_auth_none)),
        )
    WordChoices(
        options.map { it.third },
        options.indexOfFirst { (isQuery, none) -> if (none) authNone else !authNone && authIsQuery == isQuery },
        onPick = { onPick(options[it].first, options[it].second) },
    )
}

/** One stepper button of the daily-requests control (48 dp target inside the pill). */
@Composable
internal fun ApiStepperButton(
    symbol: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val c = Cp.colors
    Box(
        Modifier.size(Space.touch).clip(CircleShape)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClickLabel = stringResource(R.string.api_service_daily_label),
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            symbol,
            style = MaterialTheme.typography.titleMedium,
            color = if (enabled) c.labelPrimary else c.labelTertiary,
        )
    }
}

/** One labelled text field of the form (password-masked and URI variants included). */
@Composable
internal fun ApiFormField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        )
    }
}

/** The review's expanded declared params (plus any query names without a declared spec). */
@Composable
internal fun ApiEndpointParams(endpoint: ApiEndpointFormState) {
    val c = Cp.colors
    Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        endpoint.params.forEach { param ->
            Text(
                "├ ${param.name} · ${describeParam(param)}",
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = c.labelSecondary,
            )
        }
        val declared = endpoint.params.map { it.name }.toSet()
        val extraQuery = endpoint.queryText.split(',').map { it.trim() }.filter { it.isNotEmpty() && it !in declared }
        if (extraQuery.isNotEmpty()) {
            Text(
                extraQuery.joinToString(", "),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = c.labelTertiary,
            )
        }
    }
}

/** The declared constraints of one endpoint parameter, as the review screen shows them. */
internal fun describeParam(param: ApiParamFormState): String {
    val bits = mutableListOf(param.type)
    param.pattern?.let { bits += it }
    if (param.values.isNotEmpty()) bits += param.values.joinToString(", ")
    if (param.min != null && param.max != null) bits += "${param.min}..${param.max}"
    return bits.joinToString(" · ")
}
