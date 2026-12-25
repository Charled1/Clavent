package dev.clavent

import android.media.MediaPlayer
import dev.clavent.engine.Capability
import dev.clavent.engine.CapabilityCall
import dev.clavent.engine.CapabilityClient
import dev.clavent.engine.CapabilityPick
import dev.clavent.engine.CapabilityResult
import dev.clavent.engine.CapabilityRoute
import dev.clavent.engine.ProviderSpec
import dev.clavent.engine.resolveCapability
import dev.clavent.keepalive.modelsForCapability
import dev.clavent.keepalive.needsChatApi
import dev.clavent.ui.offersCapabilityModel
import dev.clavent.voice.CapabilityListenRecorder
import dev.clavent.voice.PcmSpeaker
import dev.clavent.voice.RemoteListener
import dev.clavent.voice.ReplySpeaker
import dev.clavent.voice.stream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * ROADMAP 3b-3 app wiring for the capability providers: the voice controller's remote seams read the user's
 * picks ([Capability]) at every use. A remote pick that is unset, unusable or failing yields the local path
 * (null here — Android recognition, Piper or Android TTS), so every take and reply still works offline.
 */
internal fun ClaventApp.wireCapabilityVoice() {
    voice.remoteListenerProvider = { remoteListener() }
}

/** The picked remote speech-to-text take, or null when speech-to-text stays on the phone. */
internal fun ClaventApp.remoteListener(): RemoteListener? {
    val route = capabilityRoute(Capability.SPEECH_TO_TEXT)
    val spec = route?.let { capabilitySpec(it.pick) }
    if (spec == null) return null
    val client = CapabilityClient()
    val call = CapabilityCall(spec, route.pick.model, dshProviders.key(spec.id))
    return CapabilityListenRecorder(scope) { wav ->
        (client.transcribe(call, wav) as? CapabilityResult.Ok)?.value
    }
}

/** The voice that reads replies: a picked remote provider first, then Piper, then Android's voice. */
internal fun ClaventApp.replySpeaker(): ReplySpeaker? {
    val route = capabilityRoute(Capability.TEXT_TO_SPEECH)
    if (route != null) {
        val spec = capabilitySpec(route.pick)
        if (spec != null) {
            val target = CapabilityCall(spec, route.pick.model, dshProviders.key(spec.id))
            return if (target.stream() != null) {
                PcmSpeaker(scope, target)
            } else {
                RemoteReplySpeaker(
                    scope = scope,
                    client = CapabilityClient(),
                    call = target,
                    cacheDir = cacheDir,
                )
            }
        }
    }
    return piperVoice.speakerIfChosen()
}

/** The remote route for [capability], or null when the capability stays on the phone. */
internal fun ClaventApp.capabilityRoute(capability: Capability): CapabilityRoute.Remote? =
    resolveCapability(settings.capabilityPicks.value.pick(capability)) { capabilityUsable(capability, it) }
        as? CapabilityRoute.Remote

/** Whether [pick] may run [capability]: a set-up OpenAI-compatible service that offers the model. */
internal fun ClaventApp.capabilityUsable(
    capability: Capability,
    pick: CapabilityPick,
): Boolean {
    val spec = capabilitySpec(pick) ?: return false
    val usable =
        (spec.api == ProviderSpec.API_CHAT || !capability.needsChatApi()) &&
            (!spec.requiresKey || dshProviders.hasKey(spec.id)) &&
            offersCapabilityModel(spec, capability, pick.model, dshProviders.modelsForCapability(spec, capability))
    return usable
}

/** The configured service behind a pick, or null when it is not (or no longer) configured. */
internal fun ClaventApp.capabilitySpec(pick: CapabilityPick): ProviderSpec? = dshProviders.catalog().definitions().firstOrNull { it.id == pick.provider }

/**
 * Reads replies with a picked speech provider (ROADMAP 3b-3): downloads the audio, plays it, and reports
 * false when the provider could not answer — the controller then reads with Piper or Android instead.
 * The downloaded file lives in the cache directory and is overwritten by the next reply.
 */
private class RemoteReplySpeaker(
    private val scope: CoroutineScope,
    private val client: CapabilityClient,
    private val call: CapabilityCall,
    private val cacheDir: File,
) : ReplySpeaker {
    @Volatile private var generation = 0

    @Volatile private var player: MediaPlayer? = null

    override fun speak(
        text: String,
        onStart: () -> Unit,
        onDone: (spoken: Boolean) -> Unit,
    ) {
        val mine = ++generation
        scope.launch {
            val bytes = (client.synthesize(call, text) as? CapabilityResult.Ok)?.value
            if (mine != generation) return@launch
            if (bytes == null) {
                onDone(false)
                return@launch
            }
            val file = File(cacheDir, FILE_NAME)
            val written =
                runCatching { withContext(Dispatchers.IO) { file.writeBytes(bytes) } }.isSuccess
            if (!written) {
                if (mine == generation) onDone(false)
                return@launch
            }
            withContext(Dispatchers.Main) { play(file, mine, onStart, onDone) }
        }
    }

    private fun play(
        file: File,
        mine: Int,
        onStart: () -> Unit,
        onDone: (spoken: Boolean) -> Unit,
    ) {
        if (mine != generation) return
        val media = MediaPlayer()
        player = media
        try {
            media.setDataSource(file.path)
            media.setOnPreparedListener {
                it.start()
                onStart()
            }
            media.setOnCompletionListener {
                release(media)
                if (mine == generation) onDone(true)
            }
            media.setOnErrorListener { _, _, _ ->
                release(media)
                if (mine == generation) onDone(false)
                true
            }
            media.prepareAsync()
        } catch (_: Exception) {
            release(media)
            if (mine == generation) onDone(false)
        }
    }

    override fun stop() {
        generation++
        val media = player
        player = null
        runCatching { media?.stop() }
        runCatching { media?.release() }
    }

    private fun release(media: MediaPlayer) {
        if (player === media) player = null
        runCatching { media.release() }
    }

    private companion object {
        const val FILE_NAME = "capability-tts.mp3"
    }
}
