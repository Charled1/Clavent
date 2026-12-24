package dev.clavent.automation

import kotlinx.serialization.Serializable
import java.io.File

/** PID plus kernel start time, so recovery never kills an unrelated process after PID reuse. */
@Serializable
data class ProcessIdentity(val pid: Long, val startTime: Long)

object TaskProcessIdentity {
    fun capture(pid: Long): ProcessIdentity? {
        if (pid <= 0) return null
        val stat = runCatching { File("/proc/$pid/stat").readText() }.getOrNull() ?: return null
        val start = stat.substringAfterLast(')').trim().split(Regex("\\s+")).getOrNull(19)?.toLongOrNull() ?: return null
        return ProcessIdentity(pid, start)
    }

    fun matches(identity: ProcessIdentity): Boolean = capture(identity.pid)?.startTime == identity.startTime
}
