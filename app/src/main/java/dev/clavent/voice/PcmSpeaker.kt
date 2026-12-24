package dev.clavent.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import dev.clavent.engine.CapabilityCall
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val RATE = 24_000
private const val BUFFER_BYTES = 4800
private const val PLAYBACK_LIMIT_MS = 180_000L
private const val DRAIN_LIMIT_MS = 2000L
private const val POLL_MS = 8L

internal class PcmSpeaker(private val scope: CoroutineScope, private val call: CapabilityCall) : ReplySpeaker {
    private var job: Job? = null

    override fun speak(
        text: String,
        onStart: () -> Unit,
        onDone: (Boolean) -> Unit,
    ) {
        stop()
        job =
            scope.launch(Dispatchers.IO) {
                var track: AudioTrack? = null
                var written = 0
                var tail: Byte? = null
                try {
                    withTimeoutOrNull(PLAYBACK_LIMIT_MS) {
                        streamSpeech(call, text) { bytes ->
                            val pcm = tail?.let { byteArrayOf(it) + bytes } ?: bytes
                            val end = pcm.size - pcm.size % 2
                            tail = if (pcm.size > end) pcm.last() else null
                            if (end == 0) return@streamSpeech
                            val out =
                                track ?: newTrack().also {
                                    track = it
                                    it.play()
                                }
                            var offset = 0
                            while (offset < end) {
                                currentCoroutineContext().ensureActive()
                                val n = out.write(pcm, offset, end - offset, AudioTrack.WRITE_NON_BLOCKING)
                                check(n >= 0)
                                if (n == 0) delay(POLL_MS)
                                if (written == 0 && n > 0) onStart()
                                offset += n
                                written += n
                            }
                        }
                        track?.let { out ->
                            withTimeoutOrNull(DRAIN_LIMIT_MS) {
                                while (out.playbackHeadPosition < written / 2) delay(POLL_MS)
                            }
                        }
                    }
                } finally {
                    track?.let { out ->
                        runCatching {
                            out.pause()
                            out.flush()
                        }
                        out.release()
                    }
                }
                // A partial response must not cause the entire paragraph to be spoken again.
                onDone(written > 0)
            }
    }

    override fun stop() {
        job?.cancel()
        job = null
    }

    private fun newTrack(): AudioTrack {
        val rate = RATE
        val channel = AudioFormat.CHANNEL_OUT_MONO
        val format = AudioFormat.ENCODING_PCM_16BIT
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
            )
            .setAudioFormat(AudioFormat.Builder().setEncoding(format).setChannelMask(channel).setSampleRate(rate).build())
            .setBufferSizeInBytes(maxOf(BUFFER_BYTES, AudioTrack.getMinBufferSize(rate, channel, format)))
            .build()
    }
}
