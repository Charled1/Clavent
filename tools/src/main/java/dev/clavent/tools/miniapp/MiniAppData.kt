package dev.clavent.tools.miniapp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Keeps the newest half of an over-cap log (ADR-0061 Karar 7: log ≤ 64 KB, rotating). */
private fun rotateLog(file: File) {
    val bytes = file.readBytes()
    val keepFrom = (bytes.size - MiniAppLimits.MAX_LOG_BYTES / 2).coerceAtLeast(0)
    var start = keepFrom
    while (start < bytes.size && bytes[start] != '\n'.code.toByte()) start++
    if (start < bytes.size) start++
    file.writeBytes(bytes.copyOfRange(start, bytes.size))
}

/**
 * kv.json and log.txt of an installed mini app (ADR-0061 Karar 1, 7). These files live at the app
 * root, outside every archived version, so they survive updates and rollbacks; only
 * miniapp_storage_clear resets the kv.
 */
class MiniAppData(private val store: MiniAppStore) {
    private companion object {
        const val MAX_KEY_CHARS = 256
        const val MAX_LOG_LINES = 1000
    }

    fun kvGet(
        id: String,
        key: String,
    ): String? {
        val entry = store.requireEntry(id)
        checkKey(key)
        return readKv(entry.id, dataFile(entry.id, "kv.json"))[key]
    }

    fun kvSet(
        id: String,
        key: String,
        value: String,
    ) {
        val entry = store.requireEntry(id)
        checkKey(key)
        val data = readKv(entry.id, dataFile(entry.id, "kv.json")) + (key to value)
        val text = kvText(data)
        val bytes = text.toByteArray(Charsets.UTF_8).size
        if (bytes > MiniAppLimits.MAX_KV_BYTES) {
            throw MiniAppRejection(
                "stored data of mini app '${entry.id}' would exceed ${MiniAppLimits.MAX_KV_BYTES} bytes; " +
                    "nothing was written",
            )
        }
        writeKv(dataFile(entry.id, "kv.json"), text)
    }

    fun clearStorage(id: String) {
        val entry = store.requireEntry(id)
        writeKv(dataFile(entry.id, "kv.json"), kvText(emptyMap()))
    }

    fun logLines(
        id: String,
        lines: Int,
    ): List<String> {
        val entry = store.requireEntry(id)
        val file = dataFile(entry.id, "log.txt")
        if (!file.isFile) return emptyList()
        return file.readLines(Charsets.UTF_8).takeLast(lines.coerceIn(1, MAX_LOG_LINES))
    }

    /** Appends one line; the bridge writes here later, rotation keeps the file under the cap. */
    fun appendLog(
        id: String,
        line: String,
    ) {
        val entry = store.requireEntry(id)
        val file = dataFile(entry.id, "log.txt")
        file.parentFile.mkdirs()
        file.appendText(line + "\n", Charsets.UTF_8)
        if (file.length() > MiniAppLimits.MAX_LOG_BYTES) rotateLog(file)
    }

    private fun checkKey(key: String) {
        if (key.isBlank()) throw MiniAppRejection("key is blank")
        if (key.length > MAX_KEY_CHARS) {
            throw MiniAppRejection("key exceeds $MAX_KEY_CHARS characters")
        }
    }

    private fun dataFile(
        id: String,
        name: String,
    ): File = File(store.appDirOf(id), name)

    private fun readKv(
        id: String,
        file: File,
    ): Map<String, String> {
        if (!file.isFile) return emptyMap()
        val obj =
            runCatching { Json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject }
                .getOrElse { throw MiniAppRejection("stored data of mini app '$id' is unreadable") }
        return obj.mapValues { (_, value) ->
            (value as? JsonPrimitive)?.contentOrNull
                ?: throw MiniAppRejection("stored data of mini app '$id' is unreadable")
        }
    }

    private fun kvText(data: Map<String, String>): String =
        buildJsonObject {
            data.forEach { (key, value) -> put(key, value) }
        }.toString()

    /** Temp sibling + move, so a cut-off write never leaves a half kv.json behind. */
    private fun writeKv(
        file: File,
        text: String,
    ) {
        val tmp = File(file.parentFile, "kv.json.tmp")
        tmp.writeText(text, Charsets.UTF_8)
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}
