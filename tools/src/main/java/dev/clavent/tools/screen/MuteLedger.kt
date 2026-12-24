package dev.clavent.tools.screen

import java.io.File

/**
 * The app muted on the background screen, kept on disk with the audio mode it had before (v0.1.52 8.1).
 * If the process dies while an app is muted, the next process still knows to restore it, and restores that
 * app's previous mode instead of always writing `allow`.
 */
class MuteLedger(
    private val file: File,
    private val exec: suspend (String) -> Pair<Int, String>,
) {
    /** The muted package, as recorded on disk; null = nothing muted. */
    fun muted(): String? = entry()?.first

    /** Records [pkg] with its current mode first, then denies audio; false = the deny did not take. */
    suspend fun mute(pkg: String): Boolean {
        val (_, out) = exec("cmd appops get ${AgentScreen.quote(pkg)} PLAY_AUDIO")
        val previous = MODE.find(out)?.groupValues?.get(1) ?: "default"
        write("$pkg\t$previous")
        val ok = exec("cmd appops set ${AgentScreen.quote(pkg)} PLAY_AUDIO deny").first == 0
        if (!ok) write(null)
        return ok
    }

    /** Puts the muted app's previous mode back and clears the record; returns the package, if any. */
    suspend fun unmute(): String? {
        val (pkg, previous) = entry() ?: return null
        exec("cmd appops set ${AgentScreen.quote(pkg)} PLAY_AUDIO $previous")
        write(null)
        return pkg
    }

    private fun entry(): Pair<String, String>? =
        runCatching { file.readText() }.getOrNull()?.trim()?.split('\t')?.takeIf { it.size == 2 && it[0].isNotEmpty() }
            ?.let { it[0] to it[1] }

    /** Atomic: written to a temporary file and renamed, so a crash never leaves half a line. */
    private fun write(line: String?) {
        if (line == null) {
            file.delete()
            return
        }
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(line)
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    private companion object {
        val MODE = Regex("PLAY_AUDIO: (allow|ignore|deny|default|foreground)")
    }
}
