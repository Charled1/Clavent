package dev.clavent.engine

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** What a command did so far. [running] is its number while it goes on by itself, null when it has ended. */
data class TerminalAnswer(
    val text: String,
    val code: Int,
    val running: Int? = null,
    /** The terminal itself refused or could not start it. */
    val failed: Boolean = false,
)

/**
 * The terminal only the model uses (native/terminal). It starts with the first command, has no window, and dies with the
 * app. It decides nothing: [Workbench] asks the approval rules before a command comes here.
 */
class HiddenTerminal(
    private val program: File,
    private val home: File,
) {
    private class Live(val process: Process) {
        val waiting = ConcurrentHashMap<String, CompletableDeferred<TerminalAnswer>>()
    }

    private var live: Live? = null
    private val ids = AtomicLong()

    val available: Boolean get() = program.canExecute()

    /** Waits at most [waitMs] for the end; after that the command goes on and [read] tells what came. */
    suspend fun run(
        command: String,
        folder: String,
        waitMs: Long,
    ) = ask("run", waitMs.toString(), "$folder\n$command", waitMs)

    suspend fun read(number: Int) = ask("read", number.toString())

    suspend fun write(
        number: Int,
        text: String,
    ) = ask("write", number.toString(), text)

    /** What it wrote last, for the user's eyes: the model's own reading does not move, and one that ended stays readable. */
    suspend fun peek(number: Int) = ask("peek", number.toString())

    suspend fun stop(number: Int) = ask("stop", number.toString())

    fun close() =
        synchronized(this) {
            live?.process?.destroy()
            live = null
        }

    private suspend fun ask(
        verb: String,
        a: String,
        b: String = "",
        waitMs: Long = 0,
    ): TerminalAnswer =
        withContext(Dispatchers.IO) {
            val id = ids.incrementAndGet().toString()
            val answer = CompletableDeferred<TerminalAnswer>()
            val now = runCatching { send(id, "$id\t$verb\t$a\t${escaped(b)}\n", answer) }.getOrElse { return@withContext TerminalAnswer(it.message.orEmpty(), 1, failed = true) }
            withTimeoutOrNull(waitMs + GRACE_MS) { answer.await() }.also { now.waiting.remove(id) } ?: TerminalAnswer("the terminal did not answer", 1, failed = true)
        }

    @Synchronized
    private fun send(
        id: String,
        line: String,
        answer: CompletableDeferred<TerminalAnswer>,
    ): Live {
        val now = live?.takeIf { it.process.isAlive } ?: start().also { live = it }
        now.waiting[id] = answer
        now.process.outputStream.run {
            write(line.toByteArray())
            flush()
        }
        return now
    }

    private fun start(): Live {
        home.mkdirs()
        val process = ProcessBuilder(program.path, home.path).apply { environment().clear() }.redirectError(File("/dev/null")).start()
        return Live(process).also { now ->
            Thread({
                runCatching { process.inputStream.bufferedReader().forEachLine { line -> read(line)?.let { (id, a) -> now.waiting.remove(id)?.complete(a) } } }
                now.waiting.values.forEach { it.complete(TerminalAnswer("the terminal stopped", 1, failed = true)) }
            }, "hidden-terminal").apply { isDaemon = true }.start()
        }
    }

    private fun read(line: String): Pair<String, TerminalAnswer>? {
        val p = line.split('\t', limit = PARTS)
        if (p.size < PARTS) return null
        val (id, state, code) = p
        return id to TerminalAnswer(plain(p.last()), code.toIntOrNull() ?: 1, state.substringAfter("running:", "").toIntOrNull(), state == "refused" || state == "error")
    }

    companion object {
        private const val PARTS = 5
        private const val GRACE_MS = 5_000L

        internal fun escaped(s: String) = s.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t").replace("\r", "")

        internal fun plain(s: String): String =
            buildString {
                var i = 0
                while (i < s.length) {
                    val c = s[i++]
                    if (c != '\\' || i == s.length) {
                        append(c)
                    } else {
                        when (val x = s[i++]) {
                            'n' -> append('\n')
                            't' -> append('\t')
                            else -> append(x)
                        }
                    }
                }
            }
    }
}
