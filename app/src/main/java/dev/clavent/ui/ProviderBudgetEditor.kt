package dev.clavent.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.settings.ProviderBudget
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space

private const val MAX_TOKEN_DIGITS = 12
private const val MAX_REQUEST_DIGITS = 9

/** Per-provider daily budget editor (0 = unlimited). One-line call site from provider detail. */
@Composable
internal fun ProviderBudgetEditor(providerId: String) {
    val app = LocalContext.current.applicationContext as ClaventApp
    val budget = app.dshProviders.budget(providerId)
    val tokensState = remember(providerId) { mutableStateOf(budget.dailyTokens.toString()) }
    val requestsState = remember(providerId) { mutableStateOf(budget.dailyRequests.toString()) }
    val savedState = remember(providerId) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Text(stringResource(R.string.provider_budget_title), style = MaterialTheme.typography.labelLarge)
        OutlinedTextField(
            value = tokensState.value,
            onValueChange = { tokensState.value = it.filter { ch -> ch.isDigit() }.take(MAX_TOKEN_DIGITS) },
            label = { Text(stringResource(R.string.provider_budget_tokens)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = requestsState.value,
            onValueChange = { requestsState.value = it.filter { ch -> ch.isDigit() }.take(MAX_REQUEST_DIGITS) },
            label = { Text(stringResource(R.string.provider_budget_requests)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = {
                val t = tokensState.value.toLongOrNull() ?: 0L
                val r = requestsState.value.toIntOrNull() ?: 0
                app.dshProviders.setBudget(providerId, ProviderBudget(t, r))
                savedState.value = true
            }) { Text(stringResource(R.string.unlock_save)) }
            if (savedState.value) {
                Text(
                    stringResource(R.string.provider_budget_saved),
                    style = MaterialTheme.typography.bodySmall,
                    color = Cp.colors.labelSecondary,
                )
            }
        }
    }
}
