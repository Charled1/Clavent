package dev.clavent.tools.media

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import dev.clavent.voice.VoicePolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Local narration synthesis for `video_assemble` (ADR-0056 P3): Android TTS
 * writes each chunk to a WAV file, which is parsed and joined as mono
 * 44.1 kHz PCM for the AAC encoder. No network, provider key or credit is used.
 */
class AndroidNarrationSynthesizer(context: Context) : NarrationSynthesizer {
    private val appContext = context.applicationContext

    override suspend fun synthesize(text: String): PcmAudio {
        val chunks = VideoAudio.narrationChunks(text)
        require(chunks.isNotEmpty()) { "narration text is empty" }
        val dir = File(appContext.cacheDir, "video-narration").apply { mkdirs() }
        val files = mutableListOf<File>()
        var engine: TextToSpeech? = null
        try {
            engine =
                withTimeoutOrNull(ENGINE_TIMEOUT_MS) { createEngine() }
                    ?: throw IOException("text-to-speech start timed out")
            configureLanguage(engine)
            for (chunk in chunks) {
                val file = File(dir, "narration-${UUID.randomUUID().toString().take(8)}.wav")
                files += file
                synthesizeChunk(engine, chunk, file)
            }
            val parts =
                files.map { file ->
                    check(file.isFile && file.length() > 44) { "text-to-speech produced no audio" }
                    VideoAudio.parseWav(file.readBytes())
                }
            return VideoAudio.concatMono44100(parts)
        } finally {
            files.forEach { it.delete() }
            val created = engine
            if (created != null) {
                withContext(NonCancellable + Dispatchers.Main) {
                    runCatching { created.stop() }
                    runCatching { created.shutdown() }
                }
            }
        }
    }

    private suspend fun createEngine(): TextToSpeech =
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                var resumed = false
                lateinit var created: TextToSpeech
                created =
                    TextToSpeech(appContext) { status ->
                        if (resumed) return@TextToSpeech
                        resumed = true
                        if (status == TextToSpeech.SUCCESS) {
                            if (cont.isActive) cont.resume(created)
                        } else {
                            runCatching { created.shutdown() }
                            if (cont.isActive) {
                                cont.resumeWithException(IOException("text-to-speech engine failed to start"))
                            }
                        }
                    }
                cont.invokeOnCancellation {
                    resumed = true
                    runCatching { created.stop() }
                    runCatching { created.shutdown() }
                }
            }
        }

    private fun configureLanguage(engine: TextToSpeech) {
        val available =
            engine.availableLanguages.orEmpty().map(Locale::toLanguageTag).toSet()
        val preferred =
            VoicePolicy.preferredLanguage(available, Locale.getDefault().toLanguageTag())
        if (preferred.isNotBlank()) engine.setLanguage(Locale.forLanguageTag(preferred))
    }

    private suspend fun synthesizeChunk(
        engine: TextToSpeech,
        chunk: String,
        file: File,
    ) {
        val spoken =
            withTimeoutOrNull(CHUNK_TIMEOUT_MS) {
                withContext(Dispatchers.Main) { synthesizeChunkOnMain(engine, chunk, file) }
            }
        if (spoken == null) throw IOException("text-to-speech synthesis timed out")
    }

    private suspend fun synthesizeChunkOnMain(
        engine: TextToSpeech,
        chunk: String,
        file: File,
    ): Unit =
        suspendCancellableCoroutine { cont ->
            var finished = false
            val utteranceId = "clavent-video-narration-${UUID.randomUUID()}"

            fun finish(error: Throwable?) {
                if (finished) return
                finished = true
                if (!cont.isActive) return
                if (error == null) cont.resume(Unit) else cont.resumeWithException(error)
            }
            engine.setOnUtteranceProgressListener(
                object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit

                    override fun onDone(utteranceId: String?) = finish(null)

                    override fun onError(utteranceId: String?) = finish(IOException("text-to-speech synthesis failed"))

                    @Deprecated("Deprecated in Java")
                    override fun onError(
                        utteranceId: String?,
                        errorCode: Int,
                    ) = finish(IOException("text-to-speech synthesis failed"))
                },
            )
            cont.invokeOnCancellation {
                finished = true
                runCatching { engine.stop() }
            }
            val result = engine.synthesizeToFile(chunk, Bundle(), file, utteranceId)
            if (result != TextToSpeech.SUCCESS) {
                finish(IOException("text-to-speech synthesis failed to start"))
            }
        }

    private companion object {
        const val ENGINE_TIMEOUT_MS = 15_000L
        const val CHUNK_TIMEOUT_MS = 30_000L
    }
}
