package dev.clavent.memory

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The app's side of a book the engine keeps in [dir] (`dsh-home/android`; plugin-guard/book.js). The engine alone writes
 * `<name>.json` and the app alone writes `<name>-control.json` (the switch, what the user deleted), so neither can lose the
 * other's change.
 */
internal class EngineBook(
    private val dir: File,
    private val name: String,
    private val now: () -> Long,
) {
    @Serializable
    private data class Control(
        val enabled: Boolean = true,
        val forgotten: List<String> = emptyList(),
        val clearedAt: Long = 0,
    )

    private val book get() = File(dir, "$name.json")
    private val controlFile get() = File(dir, "$name-control.json")

    /** Whether the engine writes into the book. */
    val enabled: Boolean get() = control().enabled

    /** The entries [read] can make sense of, without what the user deleted. */
    fun <T : Any> all(
        id: (T) -> String,
        lastAt: (T) -> Long,
        read: (JsonElement) -> T,
    ): List<T> {
        val control = control()
        val entries = runCatching { json.parseToJsonElement(book.readText()).jsonObject[name]?.jsonArray }
        return entries.getOrNull().orEmpty()
            .mapNotNull { runCatching { read(it) }.getOrNull() }
            .filter { lastAt(it) > control.clearedAt && id(it) !in control.forgotten }
    }

    @Synchronized
    fun setEnabled(on: Boolean) = write(control().copy(enabled = on))

    @Synchronized
    fun forget(id: String) {
        val control = control()
        write(control.copy(forgotten = (control.forgotten - id + id).takeLast(MAX_FORGOTTEN)))
    }

    @Synchronized
    fun clear() = write(control().copy(clearedAt = now()))

    private fun control(): Control {
        val read = runCatching { json.decodeFromString<Control>(controlFile.readText()) }
        return read.getOrNull() ?: Control()
    }

    private fun write(control: Control) {
        dir.mkdirs()
        val tmp = File(dir, controlFile.name + ".tmp")
        tmp.writeText(json.encodeToString(control))
        Files.move(tmp.toPath(), controlFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    companion object {
        const val MAX_FORGOTTEN = 200
        val json =
            Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
            }
    }
}
