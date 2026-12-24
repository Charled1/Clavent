package dev.clavent.ui.settings

import androidx.annotation.StringRes
import dev.clavent.R
import dev.clavent.apivault.ApiStatus
import dev.clavent.apivault.AuthStyle
import dev.clavent.apivault.BuiltInServices
import dev.clavent.apivault.PrefsApiVault
import dev.clavent.apivault.ServiceDefinition
import dev.clavent.apivault.keySuffix
import dev.clavent.apivault.pendingServices
import java.net.URI

/**
 * Pure screen state for the API-keys vault list (ADR-0067 §10, Stitch 51): the status pill, the
 * masked-key display and the credits bar. The UI state never holds a key value — only the suffix
 * the vault exposes. The definition-form state lives in ApiServiceFormState.kt.
 */
enum class ApiKeyPill(
    @StringRes val label: Int,
) {
    CONNECTED(R.string.api_keys_connected),
    NO_KEY(R.string.api_keys_no_key),
    NO_KEY_NEEDED(R.string.api_keys_no_key_needed),
    AUTH_FAILED(R.string.api_keys_auth_failed),
    RATE_LIMITED(R.string.api_keys_rate_limited),
    CREDITS_EXHAUSTED(R.string.api_keys_credits_exhausted),
}

/** The service answered with a refusal or ran dry; [NO_KEY][ApiKeyPill.NO_KEY] only waits for the user. */
internal fun ApiKeyPill.isTrouble(): Boolean = this == ApiKeyPill.AUTH_FAILED || this == ApiKeyPill.RATE_LIMITED || this == ApiKeyPill.CREDITS_EXHAUSTED

/** How the services stand, counted for the page's opening sentence. */
internal data class KeysStanding(
    val ready: Int,
    val missing: Int,
    val trouble: Int,
    val pending: Int,
)

internal fun keysStanding(state: ApiKeysListState): KeysStanding {
    val pills = (state.builtIn + state.yours).map { it.pill }
    val missing = pills.count { it == ApiKeyPill.NO_KEY }
    val trouble = pills.count { it.isTrouble() }
    return KeysStanding(pills.size - missing - trouble, missing, trouble, state.pending.size)
}

/** The pill for one active service: no stored key first, then the real last outcome, then credits. */
fun pillFor(
    keyPresent: Boolean,
    status: ApiStatus?,
    creditsRemaining: Int?,
    keyless: Boolean = false,
): ApiKeyPill =
    when {
        keyless -> ApiKeyPill.NO_KEY_NEEDED
        !keyPresent -> ApiKeyPill.NO_KEY
        status == ApiStatus.AUTH_FAILED -> ApiKeyPill.AUTH_FAILED
        status == ApiStatus.RATE_LIMITED -> ApiKeyPill.RATE_LIMITED
        status == ApiStatus.CREDITS_EXHAUSTED || creditsRemaining == 0 -> ApiKeyPill.CREDITS_EXHAUSTED
        else -> ApiKeyPill.CONNECTED
    }

/** One active service as the list shows it; [keySuffix] is a suffix only, never the key. */
data class ApiServiceUiState(
    val id: String,
    val name: String,
    val host: String,
    val isBuiltIn: Boolean,
    val keyPresent: Boolean,
    val keySuffix: String?,
    val creditsRemaining: Int?,
    val creditsTotal: Int?,
    val status: ApiStatus?,
    val dailyCount: Int,
    val dailyLimit: Int?,
    val keyless: Boolean = false,
) {
    val pill: ApiKeyPill get() = pillFor(keyPresent, status, creditsRemaining, keyless)

    /** Null when either side of the fraction is unknown: the bar is hidden, never faked. */
    val creditsBarFraction: Float? get() = creditsFraction(creditsRemaining, creditsTotal)
}

/** One pending agent proposal as the list shows it (endpoint summary + response field count). */
data class ApiPendingUiState(
    val id: String,
    val name: String,
    val endpointMethod: String,
    val endpointHostPath: String,
    val responseFieldCount: Int,
    val dailyRequests: Int,
)

/** Everything the list screen renders, already split into its three sections. */
data class ApiKeysListState(
    val builtIn: List<ApiServiceUiState> = emptyList(),
    val yours: List<ApiServiceUiState> = emptyList(),
    val pending: List<ApiPendingUiState> = emptyList(),
) {
    val isEmpty: Boolean get() = builtIn.isEmpty() && yours.isEmpty() && pending.isEmpty()
}

/** Which service's inline key editor is open, and its current (in-memory only) draft. */
data class ApiKeyEditState(
    val editingId: String? = null,
    val draft: String = "",
)

/** The inline key editor's callbacks, bundled so the card composables stay short. */
data class ApiKeyEditActions(
    val onDraftChange: (String) -> Unit,
    val onEdit: (String) -> Unit,
    val onSave: (String) -> Unit,
    val onCancel: () -> Unit,
)

/** The list-level callbacks (delete, open a proposal, add a service), bundled like the others. */
data class ApiKeysListActions(
    val onDeleteService: (String) -> Unit,
    val onViewPending: (String) -> Unit,
    val onAddService: () -> Unit,
)

/** The last-four display of a key: eight dots plus the suffix, or dots alone when there is none. */
fun maskedKey(suffix: String?): String {
    val tail = suffix?.filter { !it.isISOControl() }?.takeLast(KEY_SUFFIX_LENGTH).orEmpty()
    return MASK_DOTS.repeat(MASK_LENGTH) + tail
}

private const val MASK_DOTS = "•"
private const val MASK_LENGTH = 8
private const val KEY_SUFFIX_LENGTH = 4

/** The known credit total behind the bar: only the built-in free tier (500, ADR-0067 §2) has one. */
fun knownCreditsTotal(serviceId: String): Int? {
    return if (serviceId == BuiltInServices.liveFootballApi.id) FOOTBALL_FREE_CREDITS else null
}

private const val FOOTBALL_FREE_CREDITS = 500

/** Remaining fraction of the known credit total, clamped; null when unknown (bar hidden). */
fun creditsFraction(
    credits: Int?,
    total: Int?,
): Float? =
    when {
        credits == null || total == null || total <= 0 -> null
        else -> (credits.toFloat() / total.toFloat()).coerceIn(0f, 1f)
    }

/** Whether [serviceId] is one of the shipped ready-made definitions (ADR-0067 §2). */
fun isBuiltInServiceId(serviceId: String): Boolean = BuiltInServices.definitions().any { it.id == serviceId }

/** Maps one stored definition plus its vault counters onto its list state. */
fun apiServiceUiState(
    def: ServiceDefinition,
    vault: PrefsApiVault,
): ApiServiceUiState {
    val usage = vault.usage(def.id)
    return ApiServiceUiState(
        id = def.id,
        name = def.name,
        host = hostOf(def),
        isBuiltIn = isBuiltInServiceId(def.id),
        keyPresent = vault.keyPresent(def.id),
        keySuffix = vault.keySuffix(def.id),
        creditsRemaining = usage.creditsRemaining,
        creditsTotal = knownCreditsTotal(def.id),
        status = usage.status,
        dailyCount = usage.dailyCount,
        dailyLimit = def.limits.dailyRequests,
        keyless = def.auth is AuthStyle.None,
    )
}

/** Maps one pending proposal onto its list summary (first endpoint, response field count). */
fun pendingUiState(def: ServiceDefinition): ApiPendingUiState {
    val first = def.endpoints.firstOrNull()
    val fields = listOf(def.response.success, def.response.credits, def.response.data).count { !it.isNullOrBlank() }
    return ApiPendingUiState(
        id = def.id,
        name = def.name,
        endpointMethod = first?.method.orEmpty(),
        endpointHostPath = hostAndBasePath(def) + (first?.path.orEmpty()),
        responseFieldCount = fields,
        dailyRequests = def.limits.dailyRequests,
    )
}

/** The whole list screen's state, read from the vault in one pass. */
fun apiKeysListState(vault: PrefsApiVault): ApiKeysListState {
    val active = vault.services().map { apiServiceUiState(it, vault) }
    return ApiKeysListState(
        builtIn = active.filter { it.isBuiltIn },
        yours = active.filter { !it.isBuiltIn },
        pending = vault.pendingServices().map { pendingUiState(it) },
    )
}

private fun hostOf(def: ServiceDefinition): String = URI(def.baseUrl).host ?: def.baseUrl

private fun hostAndBasePath(def: ServiceDefinition): String {
    val uri = URI(def.baseUrl)
    return (uri.host ?: def.baseUrl) + uri.rawPath.orEmpty().trimEnd('/')
}
