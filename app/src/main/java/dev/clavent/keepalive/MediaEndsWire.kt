package dev.clavent.keepalive

import android.content.Context
import android.content.SharedPreferences
import dev.clavent.ClaventApp
import dev.clavent.engine.Capability
import dev.clavent.engine.ModelFeature
import dev.clavent.engine.ModelProfile
import dev.clavent.engine.ProviderSpec
import dev.clavent.engine.Support
import dev.clavent.settings.DshProviders
import dev.clavent.tools.media.MediaEnd
import dev.clavent.tools.media.MediaEndStore
import dev.clavent.tools.media.MediaEndStoreHolder
import dev.clavent.tools.media.MediaEndsKnown
import dev.clavent.tools.media.MediaProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** The addresses the agent learned (ADR-0114) as one JSON preference. They hold no key: the app adds it on each call. */
class SavedMediaEnds(
    private val prefs: SharedPreferences,
    /** Told about each end that has shown it works. */
    private val onProven: (MediaEnd) -> Unit = {},
) : MediaEndStore {
    private val json = Json { ignoreUnknownKeys = true }
    private val data = MutableStateFlow(load())
    val flow: StateFlow<List<MediaEnd>> get() = data

    override fun all(): List<MediaEnd> = data.value

    @Synchronized
    override fun save(end: MediaEnd) {
        val others = data.value.filterNot { it.provider == end.provider && it.kind == end.kind && it.models == end.models }
        write((listOf(end) + others).take(MOST))
        if (end.provenAt != null) onProven(end)
    }

    @Synchronized
    override fun remove(
        provider: String,
        kind: String,
        model: String,
    ): Boolean {
        val next = data.value.filterNot { it.serves(provider, kind, model) || (it.provider == provider && it.kind == kind && model in it.models) }
        val removed = next.size < data.value.size
        if (removed) write(next)
        return removed
    }

    private fun write(next: List<MediaEnd>) {
        data.value = next
        prefs.edit().putString(KEY, json.encodeToString(next)).apply()
    }

    private fun load(): List<MediaEnd> = runCatching { json.decodeFromString<List<MediaEnd>>(prefs.getString(KEY, "[]")!!) }.getOrDefault(emptyList())

    private companion object {
        const val KEY = "ends"
        const val MOST = 100
    }
}

/** Installed once before the tool registry builds the media tools, like [installMediaImageGate]. */
internal fun installMediaEnds(app: ClaventApp) {
    if (MediaEndStoreHolder.store !== MediaEndStore.None) return
    MediaEndStoreHolder.store =
        SavedMediaEnds(app.getSharedPreferences("media_ends", Context.MODE_PRIVATE)) { end ->
            val feature = if (end.kind == KIND_VIDEO) ModelFeature.VIDEO else ModelFeature.IMAGE
            end.models.filterNot { it.endsWith("*") }.forEach { model ->
                app.dshProviders.profiles.update(end.provider, model) { it.copy(probes = it.probes + (feature to true)) }
            }
        }
}

/**
 * The models [spec] offers for [capability]: its own list, and for pictures and videos also the ones whose address
 * is built in or was learned, because some providers leave them out of their list (NVIDIA lists only chat models).
 */
internal fun DshProviders.modelsForCapability(
    spec: ProviderSpec,
    capability: Capability,
): List<String> {
    val kind = capability.mediaKind() ?: return capabilityModelsFor(spec)
    val learned = MediaEndStoreHolder.store.all().filter { it.provider == spec.id && it.kind == kind }.flatMap { it.models }.filterNot { it.endsWith("*") }
    return (MediaEndsKnown.models(spec.baseUrl, kind) + learned + capabilityModelsFor(spec)).distinct()
}

/** Whether a provider's kind of chat API matters for [Capability]: pictures and videos have addresses of their own. */
internal fun Capability.needsChatApi(): Boolean = mediaKind() == null

private fun Capability.mediaKind(): String? =
    when (this) {
        Capability.IMAGE -> KIND_IMAGE
        Capability.VIDEO -> KIND_VIDEO
        else -> null
    }

/** The configured providers as the media tools see them, with the models known to make pictures or videos. */
internal fun DshProviders.mediaProviders(): List<MediaProvider> =
    catalog().definitions().map { spec ->
        val seen = profiles.all.value[spec.id].orEmpty()

        fun making(
            capability: Capability,
            feature: ModelFeature,
        ) = modelsForCapability(spec, capability).filter { (seen[it] ?: ModelProfile()).resolve(it, feature).state == Support.YES }
        MediaProvider(
            id = spec.id,
            displayName = spec.displayName,
            baseUrl = spec.baseUrl.trimEnd('/'),
            api = spec.api,
            models = modelsFor(spec),
            key = key(spec.id),
            imageModels = making(Capability.IMAGE, ModelFeature.IMAGE),
            videoModels = making(Capability.VIDEO, ModelFeature.VIDEO),
        )
    }

private const val KIND_IMAGE = "image"
private const val KIND_VIDEO = "video"
