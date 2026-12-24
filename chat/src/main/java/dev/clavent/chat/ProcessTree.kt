package dev.clavent.chat

// G2/A1: extracted from ChatSession.kt (app) so TaskRunner in :automation can walk process
// trees too. Public since the extraction: ChatSession (app) and its tests use them.

// ---------------------------------------------------------------- engine process tree (ChatRun.end)

/** Same-uid descendants of [root], breadth-first; the wrapper itself is not included. */
fun descendantsOf(root: Long): List<Long> = descendantsOfStrict(root).getOrDefault(emptyList())

/** Strict variant used at task lifetime boundaries: an unreadable /proc is failure, never an empty tree. */
fun descendantsOfStrict(
    root: Long,
    procDir: java.io.File = java.io.File("/proc"),
    myUid: String = android.os.Process.myUid().toString(),
): Result<List<Long>> =
    processMapStrict(procDir, myUid).map { parents ->
        val kids = parents.entries.groupBy({ it.value }, { it.key })
        val out = mutableListOf<Long>()
        val queue = java.util.ArrayDeque<Long>()
        kids[root].orEmpty().forEach { queue.addLast(it) }
        while (queue.isNotEmpty()) {
            val child = queue.removeFirst()
            if (child !in out) {
                out += child
                kids[child].orEmpty().forEach { queue.addLast(it) }
            }
        }
        out
    }

/** pid -> parent for every visible process of this app's uid. Only a vanished pid (ENOENT) is skipped. */
fun processMapStrict(
    procDir: java.io.File = java.io.File("/proc"),
    myUid: String = android.os.Process.myUid().toString(),
): Result<Map<Long, Long>> =
    runCatching {
        val entries = procDir.listFiles() ?: throw java.io.IOException("cannot list /proc")
        val map = mutableMapOf<Long, Long>()
        entries.forEach { processDir ->
            val id = processDir.name.toLongOrNull() ?: return@forEach
            val statusFile = java.io.File(processDir, "status")
            if (statusFile.isDirectory) throw java.io.IOException("unreadable /proc status")
            val status =
                try {
                    statusFile.readText()
                } catch (_: java.io.FileNotFoundException) {
                    return@forEach // the process exited between listFiles() and readText()
                }
            val parent = statusParent(status, myUid) ?: return@forEach
            map[id] = parent
        }
        map
    }

/**
 * One /proc/<pid>/status: the parent pid when the process belongs to [myUid], else null (kthreads and other
 * apps never link). PPid 0 is retained for the all-same-uid baseline; [statusLink] excludes it for tree walks.
 */
fun statusParent(
    content: String,
    myUid: String,
): Long? {
    var ppid: Long? = null
    var mine = false
    for (line in content.lineSequence()) {
        when {
            line.startsWith("PPid:") -> ppid = line.substringAfter(':').trim().toLongOrNull()
            line.startsWith("Uid:") -> mine = line.substringAfter(':').trim().split(Regex("\\s+")).firstOrNull() == myUid
            else -> continue
        }
        if (ppid != null && mine) break
    }
    return ppid?.takeIf { mine }
}

/** Parent link for a non-root process; pure and unit-tested with a captured status file. */
fun statusLink(
    content: String,
    myUid: String,
): Long? = statusParent(content, myUid)?.takeIf { it > 0 }
