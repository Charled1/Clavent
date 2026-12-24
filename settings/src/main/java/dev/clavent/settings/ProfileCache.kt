package dev.clavent.settings

import android.content.SharedPreferences
import dev.clavent.engine.ModelFeature
import dev.clavent.engine.ModelProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json

typealias Profiles = Map<String, Map<String, ModelProfile>>

/** Only evidence, timestamps and model ids. No endpoint credentials, prompts or responses. */
class ProfileCache(private val prefs: SharedPreferences) {
    private val json = Json { ignoreUnknownKeys = true }
    private val data =
        MutableStateFlow(
            runCatching { json.decodeFromString<Profiles>(prefs.getString("profiles", null) ?: "{}") }
                .getOrDefault(emptyMap()),
        )
    val all = data.asStateFlow()

    fun scanned(
        provider: String,
        profiles: Map<String, ModelProfile>,
    ) {
        val previous = data.value[provider].orEmpty()
        val now = System.currentTimeMillis()
        val next =
            profiles.mapValues { (model, profile) ->
                val old = previous[model]
                profile.copy(scannedAt = now, overrides = old?.overrides.orEmpty(), probes = old?.probes.orEmpty())
            }
        val retained = previous.filterValues { it.overrides.isNotEmpty() || it.probes.isNotEmpty() }
        val local = retained.mapValues { ModelProfile(overrides = it.value.overrides, probes = it.value.probes) }
        save(data.value + (provider to (local + next)))
    }

    fun update(
        provider: String,
        model: String,
        change: (ModelProfile) -> ModelProfile,
    ) {
        val current = data.value[provider].orEmpty()
        save(data.value + (provider to (current + (model to change(current[model] ?: ModelProfile())))))
    }

    fun delete(provider: String) = save(data.value - provider)

    internal fun vision(base: Map<String, Map<String, Boolean>>): Map<String, Map<String, Boolean>> {
        val result = base.toMutableMap()
        data.value.forEach { (provider, models) ->
            val extra =
                models.mapNotNull { (model, p) ->
                    val flag = p.overrides[ModelFeature.VISION] ?: p.probes[ModelFeature.VISION] ?: p.advertised[ModelFeature.VISION]
                    flag?.let { model to it }
                }.toMap()
            if (extra.isNotEmpty()) result[provider] = result[provider].orEmpty() + extra
        }
        return result
    }

    private fun save(next: Profiles) {
        data.value = next
        prefs.edit().putString("profiles", json.encodeToString(next)).apply()
    }
}
