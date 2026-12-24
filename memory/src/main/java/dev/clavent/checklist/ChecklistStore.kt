package dev.clavent.checklist

import dev.clavent.settings.ProviderSecrets
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

@Serializable
data class ChecklistVersion(
    val content: String,
    val savedAt: Long,
    val source: String? = null,
)

@Serializable
data class Checklist(
    val id: String,
    val title: String,
    val content: String,
    val versions: List<ChecklistVersion>,
    val updatedAt: Long,
)

/** Encrypted local checklist store (Mika parity). Values live in Android Keystore-backed [ProviderSecrets]. */
class ChecklistStore(private val secrets: ProviderSecrets) {
    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    fun all(): List<Checklist> {
        try {
            return read(KEY)?.sortedByDescending(Checklist::updatedAt).orEmpty()
        } catch (e: ChecklistCorruptException) {
            val recovered =
                try {
                    read(BACKUP_KEY)
                } catch (backupError: ChecklistCorruptException) {
                    throw ChecklistCorruptException("checklists and backup are unreadable", backupError)
                }
            if (recovered == null) throw e
            // Restore the last known-good encrypted value before exposing it to an editor.
            secrets.put(KEY, json.encodeToString(recovered))
            return recovered.sortedByDescending(Checklist::updatedAt)
        }
    }

    /** Null means no value; malformed or undecryptable data is never treated as an empty store. */
    private fun read(key: String): List<Checklist>? {
        if (!secrets.has(key)) return null
        val raw = secrets.get(key) ?: throw ChecklistCorruptException("encrypted checklist value is unreadable")
        return runCatching { json.decodeFromString<List<Checklist>>(raw) }.getOrElse {
            throw ChecklistCorruptException("checklist JSON is malformed", it)
        }
    }

    @Synchronized
    fun upsert(
        title: String,
        content: String,
        existingId: String? = null,
        source: String? = null,
        expectedUpdatedAt: Long? = null,
    ): Checklist {
        val current = all()
        // A revision token must be unique even when two editors save in the same millisecond.
        val now = maxOf(System.currentTimeMillis(), (current.maxOfOrNull(Checklist::updatedAt) ?: 0L) + 1L)
        val cleanContent = content.trim().take(MAX_CONTENT)
        val cleanTitle =
            title.trim().take(MAX_TITLE).ifBlank {
                cleanContent.lineSequence().firstOrNull()?.take(MAX_TITLE).orEmpty().ifBlank { "Checklist" }
            }
        val old = current.firstOrNull { it.id == existingId }
        if (expectedUpdatedAt != null && old?.updatedAt != expectedUpdatedAt) throw StaleChecklistException()
        val version = ChecklistVersion(cleanContent, now, source)
        val item =
            Checklist(
                id = old?.id ?: UUID.randomUUID().toString().take(8),
                title = cleanTitle,
                content = cleanContent,
                versions = (old?.versions.orEmpty() + version).takeLast(MAX_VERSIONS),
                updatedAt = now,
            )
        val next = (current.filterNot { it.id == item.id } + item).sortedByDescending(Checklist::updatedAt).take(MAX_LISTS)
        val encoded = json.encodeToString(next)
        secrets.put(KEY, encoded)
        secrets.put(BACKUP_KEY, encoded)
        return item
    }

    @Synchronized
    fun delete(id: String): Boolean {
        val current = all()
        return current.any { it.id == id }.also { exists ->
            if (exists) {
                val encoded = json.encodeToString(current.filterNot { it.id == id })
                secrets.put(KEY, encoded)
                secrets.put(BACKUP_KEY, encoded)
            }
        }
    }

    @Synchronized
    fun useNext(
        id: String,
        instruction: String,
    ): String? {
        val item = all().firstOrNull { it.id == id } ?: return null
        return listOf(instruction.trim(), item.content).filter(String::isNotBlank).joinToString("\n\n")
    }

    companion object {
        const val KEY = "checklists_v1"
        const val BACKUP_KEY = "checklists_v1_backup"
        const val MAX_LISTS = 30
        const val MAX_VERSIONS = 10
        const val MAX_TITLE = 100
        const val MAX_CONTENT = 12_000
    }
}

class StaleChecklistException : IllegalStateException("checklist changed in another editor")

class ChecklistCorruptException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)
