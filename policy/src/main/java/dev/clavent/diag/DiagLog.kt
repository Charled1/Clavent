package dev.clavent.diag

import android.content.Context
import android.os.Build
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Single on-device log the user can copy into a bug report (Teşhis tab).
 * Never write tokens or notification contents here.
 *
 * Writes are queued to one background writer thread (perf item 10): [log] never touches the disk on
 * the caller's thread. [read] and [clear] flush first, and an uncaught-exception handler installed
 * by [init] flushes before delegating, so a crash loses at most the lines still in the bounded queue.
 */
object DiagLog {
    private val TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")

    @Volatile private var writer: DiagWriter? = null

    @Volatile private var crashHandlerInstalled = false

    fun init(context: Context) {
        val target = File(context.filesDir, "logs/diag.log").apply { parentFile?.mkdirs() }
        if (writer == null) {
            writer = DiagWriter(target)
            installCrashFlush()
        }
    }

    fun log(
        tag: String,
        message: String,
    ) {
        writer?.enqueue("${LocalDateTime.now().format(TIME)} [$tag] $message")
    }

    fun error(
        tag: String,
        message: String,
        t: Throwable? = null,
    ) = log(tag, "ERROR $message" + (t?.let { "\n" + it.stackTraceToString() } ?: ""))

    fun read(): String {
        val current = writer ?: return ""
        current.flush()
        return runCatching { current.file.readText() }.getOrDefault("")
    }

    fun clear() {
        writer?.clear()
    }

    /** Blocks until every line queued so far is on disk; the stop/crash hook for callers that need it. */
    fun flush(timeoutMs: Long = DiagWriter.DEFAULT_FLUSH_MS) {
        writer?.flush(timeoutMs)
    }

    private fun installCrashFlush() {
        synchronized(this) {
            if (crashHandlerInstalled) return
            crashHandlerInstalled = true
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { writer?.flush(CRASH_FLUSH_MS) }
            previous?.uncaughtException(thread, error)
        }
    }

    private const val CRASH_FLUSH_MS = 2_000L

    fun deviceSummary(context: Context): String {
        val pkg = context.packageManager.getPackageInfo(context.packageName, 0)
        return buildString {
            appendLine("App: ${pkg.versionName} (${pkg.longVersionCode})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), build ${Build.DISPLAY}")
            appendLine("ABI: ${Build.SUPPORTED_ABIS.joinToString()}")
        }
    }
}

/**
 * The single background writer behind [DiagLog]: a bounded FIFO queue drained by one daemon thread.
 * [enqueue] never blocks; past [capacity] the newest line is dropped and counted in [droppedCount].
 * Rotation matches the old synchronous log: past [maxBytes] the file keeps its last half.
 */
class DiagWriter(
    val file: File,
    capacity: Int = DEFAULT_CAPACITY,
    private val maxBytes: Int = DEFAULT_MAX_BYTES,
    autoStart: Boolean = true,
) {
    private sealed interface Command {
        data class Line(
            val text: String,
        ) : Command

        data class Clear(
            val latch: CountDownLatch,
        ) : Command

        object Stop : Command
    }

    private val queue = LinkedBlockingQueue<Command>(capacity)
    private val enqueued = AtomicLong(0)
    private val written = AtomicLong(0)
    private val dropped = AtomicLong(0)

    @Volatile private var accepting = true

    private var thread: Thread? = null

    /** Lines refused so far because the bounded queue was full (or the writer had stopped). */
    val droppedCount: Long get() = dropped.get()

    init {
        if (autoStart) start()
    }

    fun start() {
        if (thread != null) return
        runCatching { file.parentFile?.mkdirs() }
        thread =
            Thread({ loop() }, "diag-writer").apply {
                isDaemon = true
                start()
            }
    }

    fun enqueue(line: String): Boolean {
        if (!accepting || !queue.offer(Command.Line(line))) {
            dropped.incrementAndGet()
            return false
        }
        enqueued.incrementAndGet()
        return true
    }

    /** Waits until every line enqueued so far has been processed, or [timeoutMs] elapses. */
    fun flush(timeoutMs: Long = DEFAULT_FLUSH_MS) {
        val target = enqueued.get()
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (written.get() < target && System.nanoTime() < deadline) {
            runCatching { Thread.sleep(FLUSH_POLL_MS) }.onFailure { failure ->
                if (failure is InterruptedException) Thread.currentThread().interrupt()
            }
        }
    }

    /** Flushes, then truncates the log in queue order; lines queued afterwards are kept. */
    fun clear() {
        flush()
        val latch = CountDownLatch(1)
        val command = Command.Clear(latch)
        var offered = queue.offer(command)
        var spins = 0
        while (!offered && spins < CLEAR_SPINS) {
            spins++
            runCatching { Thread.sleep(CLEAR_SPIN_MS) }.onFailure { failure ->
                if (failure is InterruptedException) Thread.currentThread().interrupt()
            }
            offered = queue.offer(command)
        }
        if (offered) runCatching { latch.await(CLEAR_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
    }

    /** Refuses new lines, drains the queue (queued lines still land), then joins the writer thread. */
    fun stop() {
        accepting = false
        val current = thread ?: return
        flush(STOP_FLUSH_MS)
        offerStop()
        runCatching { current.join(STOP_JOIN_MS) }
    }

    private fun offerStop() {
        var offered = queue.offer(Command.Stop)
        var spins = 0
        while (!offered && spins < CLEAR_SPINS) {
            spins++
            runCatching { Thread.sleep(CLEAR_SPIN_MS) }.onFailure { failure ->
                if (failure is InterruptedException) Thread.currentThread().interrupt()
            }
            offered = queue.offer(Command.Stop)
        }
    }

    private fun loop() {
        var command = pollCommand()
        while (command != null && command !is Command.Stop) {
            process(command)
            command = pollCommand()
        }
    }

    private fun pollCommand(): Command? = runCatching { queue.poll(POLL_MS, TimeUnit.MILLISECONDS) }.getOrNull()

    private fun process(command: Command) {
        when (command) {
            is Command.Line -> {
                rotateIfNeeded()
                runCatching { file.appendText(command.text + "\n") }
                written.incrementAndGet()
            }
            is Command.Clear -> {
                runCatching { file.writeText("") }
                command.latch.countDown()
            }
            is Command.Stop -> Unit
        }
    }

    private fun rotateIfNeeded() {
        runCatching {
            if (file.length() > maxBytes) {
                val tail = file.readText().takeLast(maxBytes / 2)
                file.writeText(tail)
            }
        }
    }

    companion object {
        const val DEFAULT_CAPACITY = 512
        const val DEFAULT_MAX_BYTES = 512 * 1024
        const val DEFAULT_FLUSH_MS = 5_000L
        private const val POLL_MS = 50L
        private const val FLUSH_POLL_MS = 2L
        private const val CLEAR_SPINS = 20
        private const val CLEAR_SPIN_MS = 5L
        private const val CLEAR_TIMEOUT_MS = 5_000L
        private const val STOP_FLUSH_MS = 5_000L
        private const val STOP_JOIN_MS = 2_000L
    }
}
