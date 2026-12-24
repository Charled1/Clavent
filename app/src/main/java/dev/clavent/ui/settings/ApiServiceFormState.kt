package dev.clavent.ui.settings

import dev.clavent.apivault.AuthStyle
import dev.clavent.apivault.Endpoint
import dev.clavent.apivault.Limits
import dev.clavent.apivault.Param
import dev.clavent.apivault.ResponseShape
import dev.clavent.apivault.ServiceDefinition
import dev.clavent.apivault.ServiceDefinitions
import java.net.URI

/**
 * Pure form state for the service-definition screen (ADR-0067 §10, Stitch 52). The key is
 * deliberately not part of this state: the page keeps it in a separate field that is cleared
 * right after saving, and [buildServiceDefinition] only ever builds the key-less definition.
 */
data class ApiParamFormState(
    val name: String,
    val type: String,
    val pattern: String? = null,
    val min: Long? = null,
    val max: Long? = null,
    val values: List<String> = emptyList(),
)

/** One endpoint row of the definition form; [expanded] mirrors the mockup's open row. */
data class ApiEndpointFormState(
    val name: String = "",
    val method: String = "GET",
    val path: String = "",
    val queryText: String = "",
    val body: List<String> = emptyList(),
    val bodyAs: String = Endpoint.BODY_JSON,
    val params: List<ApiParamFormState> = emptyList(),
    val expanded: Boolean = true,
)

data class ApiServiceFormState(
    val name: String,
    val baseUrl: String,
    val authIsQuery: Boolean,
    val authName: String,
    val authNone: Boolean = false,
    val dailyRequests: Int,
    val minIntervalMs: Long,
    val endpoints: List<ApiEndpointFormState>,
    val responseSuccess: String,
    val responseCredits: String,
    val responseData: String,
    val isManual: Boolean,
)

/** The definition screen's display state, bundled so the content composable stays short. */
data class ApiServiceFormUiState(
    val form: ApiServiceFormState,
    val keyDraft: String = "",
    val invalid: Boolean = false,
    val addressChanged: Boolean = false,
)

/** The definition screen's callbacks, bundled so the content composable stays short. */
data class ApiServiceFormActions(
    val onFormChange: (ApiServiceFormState) -> Unit,
    val onKeyChange: (String) -> Unit,
    val onReject: () -> Unit,
    val onApprove: () -> Unit,
)

/** The daily-requests stepper range (ADR-0067 §4): the core's own 1..1000. */
fun clampDailyRequests(value: Int): Int {
    return value.coerceIn(ServiceDefinitions.MIN_DAILY_REQUESTS, ServiceDefinitions.MAX_DAILY_REQUESTS)
}

/** A pasted key loses its surrounding whitespace; internal characters are kept as pasted. */
fun normalizeKeyInput(raw: String): String = raw.trim()

/** The key to store, or null when the field is blank (nothing to store). */
fun savedKeyOrNull(raw: String): String? = normalizeKeyInput(raw).ifBlank { null }

/** The service slug derived from a display name for a manually added service (ADR-0067 §2). */
fun slugifyServiceId(name: String): String {
    val folded =
        buildString {
            name.forEach { ch ->
                append(
                    when (ch) {
                        'ç', 'Ç' -> "c"
                        'ğ', 'Ğ' -> "g"
                        'ı', 'İ' -> "i"
                        'ö', 'Ö' -> "o"
                        'ş', 'Ş' -> "s"
                        'ü', 'Ü' -> "u"
                        else -> ch.toString()
                    },
                )
            }
        }
    return folded.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
}

/** The review form for an agent proposal (endpoints read-only) or an existing definition. */
fun formStateFrom(def: ServiceDefinition): ApiServiceFormState =
    ApiServiceFormState(
        name = def.name,
        baseUrl = def.baseUrl,
        authIsQuery = def.auth is AuthStyle.Query,
        authName =
            when (val auth = def.auth) {
                is AuthStyle.Query -> auth.name
                is AuthStyle.Header -> auth.name
                is AuthStyle.None -> ""
            },
        authNone = def.auth is AuthStyle.None,
        dailyRequests = clampDailyRequests(def.limits.dailyRequests),
        minIntervalMs = def.limits.minIntervalMs,
        endpoints =
            def.endpoints.mapIndexed { index, endpoint ->
                ApiEndpointFormState(
                    name = endpoint.name,
                    method = endpoint.method,
                    path = endpoint.path,
                    queryText = endpoint.query.joinToString(", "),
                    body = endpoint.body,
                    bodyAs = endpoint.bodyAs,
                    params =
                        endpoint.params.map { (name, param) ->
                            ApiParamFormState(
                                name = name,
                                type = param.type,
                                pattern = param.pattern,
                                min = param.min,
                                max = param.max,
                                values = param.values.orEmpty(),
                            )
                        },
                    expanded = index == 0,
                )
            },
        responseSuccess = def.response.success.orEmpty(),
        responseCredits = def.response.credits.orEmpty(),
        responseData = def.response.data.orEmpty(),
        isManual = false,
    )

/** The blank form behind "+ Servis ekle": one empty endpoint row, the core's default limits. */
fun manualFormState(): ApiServiceFormState =
    ApiServiceFormState(
        name = "",
        baseUrl = "",
        authIsQuery = true,
        authName = "api_key",
        dailyRequests = 100,
        minIntervalMs = 1000L,
        endpoints = listOf(ApiEndpointFormState()),
        responseSuccess = "",
        responseCredits = "",
        responseData = "",
        isManual = true,
    )

/**
 * Builds and validates the definition behind a form. [existingId] keeps a proposal's id; a
 * manual form derives the slug from its name. Path placeholders without a declared spec get a
 * plain string spec (manual rows only carry name/path/query); validation still fails closed.
 */
fun buildServiceDefinition(
    form: ApiServiceFormState,
    existingId: String?,
): Result<ServiceDefinition> {
    val endpoints =
        form.endpoints.map { row ->
            val declared =
                row.params.associate { param ->
                    val spec =
                        Param(
                            type = param.type,
                            pattern = param.pattern,
                            min = param.min,
                            max = param.max,
                            values = param.values.ifEmpty { null },
                        )
                    param.name to spec
                }
            val placeholders = ServiceDefinitions.placeholdersOf(row.path.trim())
            val params = declared + placeholders.filter { it !in declared }.associateWith { Param(type = "string") }
            Endpoint(
                name = row.name.trim(),
                method = row.method,
                path = row.path.trim(),
                query = row.queryText.split(',').map { it.trim() }.filter { it.isNotEmpty() },
                params = params,
                body = row.body,
                bodyAs = row.bodyAs,
            )
        }
    val auth =
        when {
            form.authNone -> AuthStyle.None
            form.authIsQuery -> AuthStyle.Query(form.authName.trim())
            else -> AuthStyle.Header(form.authName.trim())
        }
    val def =
        ServiceDefinition(
            id = existingId ?: slugifyServiceId(form.name),
            name = form.name.trim(),
            baseUrl = form.baseUrl.trim(),
            auth = auth,
            endpoints = endpoints,
            response =
                ResponseShape(
                    success = form.responseSuccess.trim().ifBlank { null },
                    credits = form.responseCredits.trim().ifBlank { null },
                    data = form.responseData.trim().ifBlank { null },
                ),
            limits = Limits(dailyRequests = clampDailyRequests(form.dailyRequests), minIntervalMs = form.minIntervalMs),
        )
    return ServiceDefinitions.validate(def)
}

/**
 * True when saving [form] would move the service to a different base address or key placement
 * than the [saved] active definition (V-1): the vault clears the stored key in that case, so
 * the form warns and the user re-enters the key. Comparison uses the validated (normalized)
 * definition; while the typed address is still invalid, the raw host text is compared instead.
 */
fun addressOrAuthChanged(
    form: ApiServiceFormState,
    saved: ServiceDefinition,
): Boolean {
    val built = buildServiceDefinition(form, existingId = saved.id).getOrNull()
    return if (built != null) {
        built.baseUrl != saved.baseUrl || built.auth != saved.auth
    } else {
        hostText(form.baseUrl) != hostText(saved.baseUrl) || formAuth(form) != saved.auth
    }
}

private fun formAuth(form: ApiServiceFormState): AuthStyle =
    when {
        form.authNone -> AuthStyle.None
        form.authIsQuery -> AuthStyle.Query(form.authName.trim())
        else -> AuthStyle.Header(form.authName.trim())
    }

private fun hostText(baseUrl: String): String =
    runCatching { URI(baseUrl.trim()).host }.getOrNull()?.lowercase() ?: baseUrl.trim().lowercase()
