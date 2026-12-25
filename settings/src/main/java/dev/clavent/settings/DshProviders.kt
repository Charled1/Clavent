package dev.clavent.settings

import android.content.Context
import android.content.SharedPreferences
import dev.clavent.engine.ModelLimits
import dev.clavent.engine.Provider
import dev.clavent.engine.ProviderCatalog
import dev.clavent.engine.ProviderSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json

/**
 * Model services shown in Settings. Definitions are plain prefs; key values live only in [SecretStore].
 *
 * Cold start (perf report #3): the prefs file and both JSON snapshots load lazily on first use, not
 * at construction — Application wiring builds this on the main thread but nothing needs it there.
 */
class DshProviders private constructor(
    prefsProvider: () -> SharedPreferences,
    private val secrets: ProviderSecrets,
) {
    constructor(
        context: Context,
        secrets: ProviderSecrets = SecretStore(context),
    ) : this({ context.getSharedPreferences("dsh_providers", Context.MODE_PRIVATE) }, secrets)

    private val prefs by lazy { prefsProvider() }
    private val json = Json { ignoreUnknownKeys = true }
    private val _custom by lazy { MutableStateFlow(load()) }
    val custom: StateFlow<List<ProviderSpec>> get() = _custom
    private val _modelOverrides by lazy { MutableStateFlow(loadModelOverrides()) }
    val modelOverrides: StateFlow<Map<String, List<String>>> get() = _modelOverrides

    private val _vision by lazy {
        val saved = prefs.getString("vision", "{}").orEmpty()
        val data = runCatching { json.decodeFromString<Map<String, Map<String, Boolean>>>(saved) }
        MutableStateFlow(data.getOrDefault(emptyMap()))
    }
    val vision: StateFlow<Map<String, Map<String, Boolean>>> get() = _vision

    val profiles by lazy { ProfileCache(prefs) }

    fun catalog() = ProviderCatalog(secrets, _custom.value, _modelOverrides.value, profiles.vision(_vision.value))

    fun capabilityModelsFor(spec: ProviderSpec): List<String> {
        val specialists = profiles.all.value[spec.id].orEmpty().filterValues { it.specialist }.keys
        return (modelsFor(spec) + specialists).distinct()
    }

    fun modelsFor(spec: ProviderSpec): List<String> = _modelOverrides.value[spec.id]?.takeIf(List<String>::isNotEmpty) ?: spec.models

    fun saveModels(
        id: String,
        models: List<String>,
        visionByModel: Map<String, Boolean> = emptyMap(),
    ) {
        val clean = models.map(String::trim).filter(String::isNotEmpty).distinct().take(500)
        if (clean.isEmpty()) return
        saveVision(_vision.value + (id to visionByModel.filterKeys { it in clean }))
        val next = _modelOverrides.value + (id to clean)
        _modelOverrides.value = next
        prefs.edit().putString("models", json.encodeToString(next)).apply()
    }

    fun engineProviders(): List<Provider> {
        val snapshot = profiles.all.value
        return catalog().engineProviders().map { provider ->
            val models = snapshot[provider.id].orEmpty()
            val limits =
                provider.models.mapNotNull { id ->
                    val profile = models[id] ?: return@mapNotNull null
                    if (profile.contextTokens == null && profile.outputTokens == null) return@mapNotNull null
                    id to ModelLimits(profile.contextTokens, profile.outputTokens)
                }.toMap()
            provider.copy(limitsByModel = limits)
        }
    }

    fun keys(): Map<String, String> = catalog().keys()

    /**
     * "Is a key saved for [id]?" — presence only, no decrypt (perf report #3: this runs in composition
     * and in the setup-wizard decision on the main thread, where a Keystore read is far too expensive).
     * Whether the stored key still decrypts is proven when the engine launches with [keys].
     */
    fun hasKey(id: String): Boolean = secrets.has(ProviderCatalog.keyName(id))

    fun key(id: String): String? = secrets.get(ProviderCatalog.keyName(id))?.takeIf(String::isNotBlank)

    fun setKey(
        id: String,
        value: String?,
    ) {
        secrets.put(ProviderCatalog.keyName(id), value)
    }

    fun upsert(spec: ProviderSpec): Boolean {
        if (!spec.isValid()) return false
        val next = _custom.value.filterNot { it.id == spec.id } + spec
        _custom.value = next
        prefs.edit().putString("custom", json.encodeToString(next)).apply()
        return true
    }

    private fun saveVision(value: Map<String, Map<String, Boolean>>) {
        _vision.value = value
        prefs.edit().putString("vision", json.encodeToString(value)).apply()
    }

    fun delete(id: String) {
        profiles.delete(id)
        saveVision(_vision.value - id)
        val next = _custom.value.filterNot { it.id == id }
        _custom.value = next
        prefs.edit().putString("custom", json.encodeToString(next)).apply()
        val models = _modelOverrides.value - id
        _modelOverrides.value = models
        prefs.edit().putString("models", json.encodeToString(models)).apply()
        secrets.put(ProviderCatalog.keyName(id), null)
    }

    private fun loadModelOverrides(): Map<String, List<String>> =
        runCatching { json.decodeFromString<Map<String, List<String>>>(prefs.getString("models", "{}")!!) }
            .getOrDefault(emptyMap())
            .filterValues { models -> models.isNotEmpty() && models.all { it.isNotBlank() } }

    private fun load(): List<ProviderSpec> =
        runCatching { json.decodeFromString<List<ProviderSpec>>(prefs.getString("custom", "[]")!!) }
            .getOrDefault(emptyList())
            .filter(ProviderSpec::isValid)

    private val _budgets by lazy { MutableStateFlow(loadBudgets()) }
    val budgets: StateFlow<Map<String, ProviderBudget>> get() = _budgets

    fun budget(id: String): ProviderBudget = _budgets.value[id] ?: ProviderBudget.UNLIMITED

    fun setBudget(
        id: String,
        budget: ProviderBudget,
    ) {
        val clean =
            ProviderBudget(
                dailyTokens = budget.dailyTokens.coerceAtLeast(0L),
                dailyRequests = budget.dailyRequests.coerceAtLeast(0),
            )
        val next = if (clean == ProviderBudget.UNLIMITED) _budgets.value - id else _budgets.value + (id to clean)
        _budgets.value = next
        prefs.edit().putString("budgets", json.encodeToString(next)).apply()
    }

    private fun loadBudgets(): Map<String, ProviderBudget> =
        runCatching { json.decodeFromString<Map<String, ProviderBudget>>(prefs.getString("budgets", "{}")!!) }
            .getOrDefault(emptyMap())
            .filterKeys { it.isNotBlank() }
}
