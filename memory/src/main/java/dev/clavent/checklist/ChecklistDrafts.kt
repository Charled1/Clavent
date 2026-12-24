package dev.clavent.checklist

import dev.clavent.settings.ProviderSecrets
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One unsaved editor session. The id is null for a new checklist; [baseUpdatedAt] protects against stale saves. */
@Serializable
data class ChecklistEditDraft(
    val existingId: String?,
    val title: String,
    val content: String,
    val baseUpdatedAt: Long?,
    val savedAt: Long,
)

/** Encrypted, bounded editor drafts so closing the app or process death does not lose checklist edits. */
class ChecklistDrafts(
    private val secrets: ProviderSecrets,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    fun load(existingId: String?): ChecklistEditDraft? = all()[keyOf(existingId)]

    @Synchronized
    fun save(draft: ChecklistEditDraft) {
        val key = keyOf(draft.existingId)
        val clean =
            draft.copy(
                title = draft.title.take(ChecklistStore.MAX_TITLE),
                content = draft.content.take(ChecklistStore.MAX_CONTENT),
                savedAt = now(),
            )
        val current = all().toMutableMap()
        if (clean.title.isBlank() && clean.content.isBlank()) {
            current.remove(key)
        } else {
            current[key] = clean
        }
        val bounded = current.entries.sortedByDescending { it.value.savedAt }.take(MAX_DRAFTS).associate { it.key to it.value }
        secrets.put(KEY, json.encodeToString(bounded))
    }

    @Synchronized
    fun clear(existingId: String?) {
        val current = all()
        current.remove(keyOf(existingId)) ?: return
        secrets.put(KEY, json.encodeToString(current))
    }

    private fun all(): MutableMap<String, ChecklistEditDraft> {
        if (!secrets.has(KEY)) return mutableMapOf()
        val raw = secrets.get(KEY) ?: throw ChecklistCorruptException("encrypted checklist drafts are unreadable")
        val decoded =
            runCatching { json.decodeFromString<Map<String, ChecklistEditDraft>>(raw) }.getOrElse {
                throw ChecklistCorruptException("checklist draft JSON is malformed", it)
            }
        return decoded.filterValues {
            it.title.length <= ChecklistStore.MAX_TITLE && it.content.length <= ChecklistStore.MAX_CONTENT
        }.toMutableMap()
    }

    private fun keyOf(id: String?) = id?.takeIf { it.isNotBlank() } ?: "new"

    companion object {
        const val KEY = "checklist_editor_drafts_v1"
        const val MAX_DRAFTS = 30
    }
}
