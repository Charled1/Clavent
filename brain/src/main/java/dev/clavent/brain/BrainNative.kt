package dev.clavent.brain

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * The Blood brain inside this process (native/beyin). It decides, this side does: the brain knows no file, no clock and
 * no network, so every byte that leaves it passes through one of the five calls below. One instance runs per process.
 */
class BrainNative(
    private val dir: File,
    private val onLine: (String) -> Unit,
) : BrainCore {
    private val inbox = LinkedBlockingQueue<ByteArray>()
    private val logs = dir.apply { mkdirs() }.listFiles().orEmpty().filter { it.name.endsWith(LOG) }.sortedBy { it.name }

    /** Runs the brain on the calling thread until [close]; 0 when it ended well, else the code of what broke it. */
    override fun run(): Int = run(MAX_LINE)

    private external fun run(maxLine: Long): Int

    override fun feed(line: String) = inbox.put(line.toByteArray())

    override fun close() = inbox.put(END)

    // Called by jni.c.

    /** An empty answer is "nothing yet", null is the end. */
    @Suppress("unused")
    private fun read(waitMs: Int): ByteArray? {
        val line = inbox.poll(waitMs.toLong(), TimeUnit.MILLISECONDS) ?: return NOTHING
        return line.takeIf { it !== END }
    }

    /** On the disk before the brain goes on: what the screen shows as done survives a dead process. */
    @Suppress("unused")
    private fun append(
        session: ByteArray,
        line: ByteArray,
    ) = FileOutputStream(log(session), true).use {
        it.write(line)
        it.write(NEWLINE)
        it.fd.sync()
    }

    @Suppress("unused")
    private fun cut(
        session: ByteArray,
        bytes: Long,
    ) = RandomAccessFile(log(session), "rw").use {
        it.setLength(bytes)
        it.fd.sync()
    }

    @Suppress("unused")
    private fun send(line: ByteArray) = onLine(String(line))

    @Suppress("unused")
    private fun stored(
        i: Int,
        part: Int,
    ): ByteArray? = logs.getOrNull(i)?.let { if (part == 0) it.name.removeSuffix(LOG).toByteArray() else it.readBytes() }

    /** The name comes from [Brain], which makes only safe ones; anything else must not reach another folder. */
    private fun log(session: ByteArray): File {
        val name = String(session)
        require(SAFE.matches(name)) { "bad session name" }
        return File(dir, name + LOG)
    }

    companion object {
        private const val LOG = ".jsonl"
        private const val NEWLINE = 10
        private const val MAX_LINE = 4L shl 20
        private val NOTHING = ByteArray(0)
        private val END = ByteArray(0)
        internal val SAFE = Regex("[A-Za-z0-9_-]{1,80}")

        /** False where the library is missing or broken; the caller reports an unavailable brain. */
        val available: Boolean by lazy {
            load("clavent_brain") || (0 until (System.getProperty("clavent.brainCopies")?.toIntOrNull() ?: 0)).any { load("clavent_brain_$it") }
        }

        /** Tests have several class loaders in one process and name the copies that are left (build.gradle.kts). */
        private fun load(name: String) = runCatching { System.loadLibrary(name) }.isSuccess
    }
}

/** A brain that takes lines and gives lines; tests put another one in its place. */
interface BrainCore {
    fun run(): Int

    fun feed(line: String)

    fun close()
}
