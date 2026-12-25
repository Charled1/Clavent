package dev.clavent.voice

import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

private const val PIPER_IDLE_MS = 60_000L

/** All native work, including disposal, is serialized. Even a cancelled listen eventually goes cold. */
internal class PiperWorker(
    private val unload: () -> Unit,
    private val idleMs: Long = PIPER_IDLE_MS,
) {
    private val executor =
        lazy {
            ScheduledThreadPoolExecutor(1) { Thread(it, "piper-tts") }.apply {
                removeOnCancelPolicy = true
                setKeepAliveTime(idleMs + 1_000L, TimeUnit.MILLISECONDS)
                allowCoreThreadTimeOut(true)
            }
        }
    private var expiry: ScheduledFuture<*>? = null

    fun execute(work: () -> Unit) {
        executor.value.execute {
            expiry?.cancel(false)
            try {
                work()
            } finally {
                // Start the timeout after playback, even if generation or the audio device failed.
                expiry = executor.value.schedule({ unload() }, idleMs, TimeUnit.MILLISECONDS)
            }
        }
    }

    fun release() {
        if (!executor.isInitialized()) return
        executor.value.execute {
            expiry?.cancel(false)
            expiry = null
            unload()
        }
    }
}
