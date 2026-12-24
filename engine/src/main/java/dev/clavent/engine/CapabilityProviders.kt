package dev.clavent.engine

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Capability providers (ROADMAP 3b-3/3b-4): beside the Ana/Hafif/Görme model roles, five phone capabilities may
 * run on a provider the user picked — speech-to-text, read-aloud speech, memory-search embeddings, image and
 * video generation. Vision is not one of them: screen and photo understanding stays with the Görme role
 * ([resolveRoleRoute] plus the vision turn route), so there is no second vision setting here.
 *
 * The speech/embedding capabilities default to their on-phone path: Android speech recognition / Android or
 * Piper reading voice / keyword memory recall. A pick resolves to its provider only while usable
 * ([resolveCapability]); any remote failure falls back to the local path ([withCapabilityFallback]). Image
 * generation has no on-phone path: unset keeps the media tool's preferred-provider behaviour, set makes that
 * provider and model the default. Audio, text or a prompt leaves the phone only on the [CapabilityRoute.Remote]
 * path (or the equivalent media-tool default).
 */
enum class Capability(val defaultModel: String) {
    SPEECH_TO_TEXT("whisper-1"),
    TEXT_TO_SPEECH("tts-1"),
    EMBEDDING("text-embedding-3-small"),
    IMAGE("gpt-image-1"),
    VIDEO("sora-2"),
}

/** One capability's picked provider and model, as it may be stored (trimmed, or null when either part is blank). */
@Serializable
data class CapabilityPick(val provider: String, val model: String)

/** Where a capability runs: the on-phone path, or one picked provider. */
sealed interface CapabilityRoute {
    data object Local : CapabilityRoute

    data class Remote(val pick: CapabilityPick) : CapabilityRoute
}

fun cleanCapabilityPick(pick: CapabilityPick?): CapabilityPick? =
    pick
        ?.takeIf { it.provider.isNotBlank() && it.model.isNotBlank() }
        ?.let { CapabilityPick(it.provider.trim(), it.model.trim()) }

/** The route a capability runs on: its picked provider when [usable], else the local on-phone path. */
fun resolveCapability(
    pick: CapabilityPick?,
    usable: (CapabilityPick) -> Boolean,
): CapabilityRoute {
    val clean = cleanCapabilityPick(pick) ?: return CapabilityRoute.Local
    return if (usable(clean)) CapabilityRoute.Remote(clean) else CapabilityRoute.Local
}

/**
 * Runs [remote] on a picked provider, falling back to [local] when the pick is absent or the remote call
 * returns nothing or fails in any way (timeout, offline, provider error). Cancellation is never swallowed.
 */
suspend fun <T> withCapabilityFallback(
    route: CapabilityRoute,
    remote: suspend () -> T?,
    local: suspend () -> T,
): T {
    if (route !is CapabilityRoute.Remote) return local()
    val value =
        try {
            remote()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
    return value ?: local()
}

/** The capability picks; a null pick means the on-phone (or otherwise default) path for that capability. */
@Serializable
data class CapabilityPicks(
    val speechToText: CapabilityPick? = null,
    val textToSpeech: CapabilityPick? = null,
    val embedding: CapabilityPick? = null,
    val image: CapabilityPick? = null,
    val video: CapabilityPick? = null,
) {
    fun pick(capability: Capability): CapabilityPick? =
        when (capability) {
            Capability.SPEECH_TO_TEXT -> speechToText
            Capability.TEXT_TO_SPEECH -> textToSpeech
            Capability.EMBEDDING -> embedding
            Capability.IMAGE -> image
            Capability.VIDEO -> video
        }

    fun with(
        capability: Capability,
        pick: CapabilityPick?,
    ): CapabilityPicks {
        val clean = cleanCapabilityPick(pick)
        return when (capability) {
            Capability.SPEECH_TO_TEXT -> copy(speechToText = clean)
            Capability.TEXT_TO_SPEECH -> copy(textToSpeech = clean)
            Capability.EMBEDDING -> copy(embedding = clean)
            Capability.IMAGE -> copy(image = clean)
            Capability.VIDEO -> copy(video = clean)
        }
    }
}

/** Capability picks as one JSON preference value; an unreadable value falls back to the on-phone defaults. */
object CapabilityPicksCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(picks: CapabilityPicks): String {
        val clean =
            CapabilityPicks(
                speechToText = cleanCapabilityPick(picks.speechToText),
                textToSpeech = cleanCapabilityPick(picks.textToSpeech),
                embedding = cleanCapabilityPick(picks.embedding),
                image = cleanCapabilityPick(picks.image),
                video = cleanCapabilityPick(picks.video),
            )
        return json.encodeToString(CapabilityPicks.serializer(), clean)
    }

    fun decode(stored: String?): CapabilityPicks {
        val parsed =
            stored
                ?.takeIf { it.isNotBlank() }
                ?.let { text -> runCatching { json.decodeFromString(CapabilityPicks.serializer(), text) }.getOrNull() }
                ?: return CapabilityPicks()
        return CapabilityPicks(
            speechToText = cleanCapabilityPick(parsed.speechToText),
            textToSpeech = cleanCapabilityPick(parsed.textToSpeech),
            embedding = cleanCapabilityPick(parsed.embedding),
            image = cleanCapabilityPick(parsed.image),
            video = cleanCapabilityPick(parsed.video),
        )
    }
}
