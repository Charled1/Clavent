package dev.clavent.game

import java.io.File

/** What the app hands to the game's process and takes back: the source, what is remembered, and why it stopped. */
internal class GameFiles(
    filesDir: File,
    id: String,
) {
    val stem = File(File(filesDir, "oyun"), id)
    private val source = File(stem.path + ".mini")
    private val state = File(stem.path + ".state")
    private val error = File(stem.path + ".error")

    fun put(
        text: String,
        remembered: String,
    ) {
        stem.parentFile?.mkdirs()
        source.writeText(text)
        state.writeText(remembered)
        error.delete()
    }

    /** What the game remembers now, and the reason when it broke; the files go away with the reading. */
    fun take(): Pair<String?, String?> {
        val kept = state.takeIf { it.isFile }?.readText()
        val why = error.takeIf { it.isFile }?.readText()
        listOf(source, state, error).forEach { it.delete() }
        return kept to why
    }
}
