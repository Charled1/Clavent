package dev.clavent.chat

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** One-time corruption notice for projects.json (report §4.8); shown once, then acknowledged. */
data class CorruptProjectNotice(
    val fileName: String,
    val preservedName: String,
    val restoredFromBackup: Boolean,
    val errorClass: String,
)

/**
 * Tasarım 5 · çekmece: a project is a name and a shared folder under the engine's home (`home/projects/<slug>`), so
 * every chat linked to it reads and writes the same files. Removing a project keeps its folder (the user's files).
 */
class ProjectStore(
    private val file: File,
    private val home: File,
    private val now: () -> Instant = { Instant.now() },
) {
    @Serializable
    data class Project(
        val slug: String,
        val name: String,
        val created: Long = 0,
    )

    private val serializer = ListSerializer(Project.serializer())
    private val backup = File(file.parentFile, file.name + ".bak")

    /** The one-time corruption notice; null once acknowledged or when nothing happened. */
    val corruption = MutableStateFlow<CorruptProjectNotice?>(null)

    /** Class name of the last transient read/preserve IO failure (kept for diagnostics; IO is not corruption). */
    @Volatile var lastIoErrorClass: String? = null
        private set

    @Volatile private var lastPreservedName: String? = null

    fun acknowledgeCorruption() {
        corruption.value = null
    }

    @Synchronized
    fun list(): List<Project> {
        val result: List<Project>? =
            if (!file.exists()) {
                // Primary gone but a .bak remains: decode it and try to re-establish the primary.
                val restored =
                    runCatching {
                        if (backup.exists()) Json.decodeFromString(serializer, backup.readText()) else null
                    }.getOrNull()
                if (restored != null) {
                    writeQuietly(restored)
                    lastPreservedName?.let { preserved ->
                        corruption.value = CorruptProjectNotice(file.name, preserved, true, "restored")
                    }
                }
                restored
            } else {
                try {
                    Json.decodeFromString(serializer, file.readText())
                } catch (e: SerializationException) {
                    recoverCorrupt(e)
                } catch (e: IOException) {
                    // Transient read failure is not corruption: leave the file untouched for a later retry.
                    lastIoErrorClass = e.javaClass.simpleName
                    emptyList()
                }
            }
        return result ?: emptyList()
    }

    // Report §4.8: never read as empty silently — preserve the corrupt file with a timestamp,
    // restore a valid .bak when there is one, and publish the one-time notice.
    private fun recoverCorrupt(primary: Exception): List<Project> {
        val preserved = preserveCorrupt()
        if (preserved == null) {
            // Could not move the corrupt file aside: it is still the only copy — never restore over it.
            corruption.value =
                CorruptProjectNotice(file.name, file.name, false, primary.javaClass.simpleName)
            return emptyList()
        }
        lastPreservedName = preserved.name
        val restored =
            runCatching {
                if (backup.exists()) Json.decodeFromString(serializer, backup.readText()) else null
            }.getOrNull()
        if (restored != null) writeQuietly(restored)
        corruption.value =
            CorruptProjectNotice(
                file.name,
                preserved.name,
                restored != null,
                primary.javaClass.simpleName,
            )
        return restored ?: emptyList()
    }

    /**
     * Moves the corrupt file aside by rename; falls back to copy+delete only after a verified copy.
     * Null when neither worked — the original must then be left exactly as it is.
     */
    private fun preserveCorrupt(): File? {
        val stamp = TIMESTAMP.format(now())
        var preserved = File(file.parentFile, "${file.name}.corrupt-$stamp")
        var suffix = 1
        while (preserved.exists()) {
            preserved = File(file.parentFile, "${file.name}.corrupt-$stamp-${suffix++}")
        }
        if (file.renameTo(preserved)) return preserved
        return try {
            file.copyTo(preserved)
            if (preserved.exists() && preserved.length() == file.length()) {
                file.delete()
                preserved
            } else {
                preserved.delete()
                null
            }
        } catch (e: IOException) {
            lastIoErrorClass = e.javaClass.simpleName
            runCatching { preserved.delete() }
            null
        }
    }

    private fun writeQuietly(all: List<Project>) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(Json.encodeToString(serializer, all))
        }
    }

    fun get(slug: String): Project? = list().firstOrNull { it.slug == slug }

    @Synchronized
    fun create(name: String): Project {
        val all = list()
        val base = slug(name)
        val taken = all.map { it.slug }.toSet()
        val free = generateSequence(2) { it + 1 }.map { "$base-$it" }.let { seq -> if (base !in taken) base else seq.first { it !in taken } }
        val p = Project(free, name.trim().take(60).ifEmpty { free }, System.currentTimeMillis())
        write(all + p)
        folder(p).mkdirs()
        return p
    }

    @Synchronized
    fun remove(slug: String) = write(list().filterNot { it.slug == slug })

    fun folder(p: Project): File = File(home, "projects/" + p.slug)

    private fun write(all: List<Project>) {
        file.parentFile?.mkdirs()
        file.writeText(Json.encodeToString(serializer, all))
        // Never mirror over the last good .bak until the just-written primary decodes cleanly.
        val primaryOk = runCatching { Json.decodeFromString(serializer, file.readText()) }.isSuccess
        if (primaryOk) runCatching { file.copyTo(backup, overwrite = true) }
    }

    companion object {
        private val TIMESTAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC)
        private val FOLD = mapOf('ç' to 'c', 'ğ' to 'g', 'ı' to 'i', 'ö' to 'o', 'ş' to 's', 'ü' to 'u', 'â' to 'a', 'î' to 'i', 'û' to 'u')

        /** A folder name from a project name: ASCII letters/digits joined by "-", at most 40 characters. */
        fun slug(name: String): String {
            val folded = name.replace("İ", "i").replace("I", "ı").lowercase().map { FOLD[it] ?: it }.joinToString("")
            return folded.replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).trim('-').ifEmpty { "proje" }
        }

        /** The line put in front of each message of a project chat (the bubble hides it, see typedText). */
        fun contextLine(
            name: String,
            folder: String,
        ) = "[Bağlam: Bu sohbet \"$name\" projesinde. Ortak klasör: $folder — bu projenin dosyalarını orada oku ve oraya kaydet.]\n"
    }
}
