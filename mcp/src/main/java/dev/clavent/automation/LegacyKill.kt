package dev.clavent.automation

/**
 * Ending a legacy (Claude Code / OpenCode in proot) task run for good. proot is only the wrapper: the engine inside
 * survives a destroyForcibly of it, and while it lives it still holds phone-mcp access — so the full-mode window
 * (TaskCalls.legacy) may close only once these processes are confirmed gone.
 */
// Public: TaskRunner (:automation) and TaskEngine (:engine) kill legacy trees through it (G2/A1).
object LegacyKill {
    /**
     * The run's processes, deepest first: the engine's tree (from its pid file; null when it was never written) and
     * the wrapper's tree, wrapper last. Snapshot it before anything is killed: orphans leave the wrapper's tree.
     */
    fun targets(
        enginePid: Long?,
        wrapperPid: Long,
        descendants: (Long) -> List<Long>,
    ): List<Long> {
        fun tree(pid: Long) = runCatching { descendants(pid) }.getOrDefault(emptyList()).asReversed() + pid
        val engine = enginePid?.takeIf { it > 0 }?.let(::tree).orEmpty()
        val wrapper = if (wrapperPid > 0) tree(wrapperPid) else emptyList()
        return (engine + wrapper).distinct()
    }

    /** SIGKILLs [targets] and waits up to [waitMs] for them to disappear; returns the ones still alive. */
    fun killAndConfirm(
        targets: List<Long>,
        signal: (Long) -> Unit,
        alive: (Long) -> Boolean,
        waitMs: Long,
        sleep: (Long) -> Unit = { Thread.sleep(it) },
    ): List<Long> {
        if (targets.isEmpty()) return emptyList()
        targets.forEach { runCatching { signal(it) } }
        val end = System.currentTimeMillis() + waitMs
        var left = targets.filter { isAlive(alive, it) }
        while (left.isNotEmpty() && System.currentTimeMillis() < end) {
            sleep(POLL_MS)
            left = left.filter { isAlive(alive, it) }
        }
        return left
    }

    /** A pid whose state cannot be read counts as alive (fails safe: the window stays open). */
    private fun isAlive(
        alive: (Long) -> Boolean,
        pid: Long,
    ) = runCatching { alive(pid) }.getOrDefault(true)

    /** Only ENOENT means dead; an unreadable status file throws and is treated as alive by [isAlive]. */
    fun alive(pid: Long): Boolean = aliveAt(pid, java.io.File("/proc"))

    internal fun aliveAt(
        pid: Long,
        procDir: java.io.File,
    ): Boolean {
        if (pid <= 0) return false
        val status = java.io.File(procDir, "$pid/status")
        if (status.isDirectory) throw java.io.IOException("unreadable /proc status")
        return try {
            status.readText()
            true
        } catch (_: java.io.FileNotFoundException) {
            false
        }
    }

    /** java.lang.Process.pid() where present, else Android's UNIXProcess `pid` field; 0 when neither works. */
    fun pidOf(p: Process): Long =
        runCatching { (Process::class.java.getMethod("pid").invoke(p) as Number).toLong() }.getOrNull()
            ?: runCatching { p.javaClass.getDeclaredField("pid").apply { isAccessible = true }.getInt(p).toLong() }.getOrNull()
            ?: 0L

    private const val POLL_MS = 50L
}
