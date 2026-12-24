package dev.clavent.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.clavent.chat.SkillDrafts

/**
 * The chat notice's "open this saved draft" handoff (C-3): each offer gets a request id and is
 * consumed exactly once, by that id. A page that opens later cannot act on a consumed request, and
 * a stale id cannot consume a newer offer — the preview opens only for the offer that asked for it.
 */
class SkillDraftHandoff {
    /** One offer: [id] keys the consume-once, [name] is the draft to preview. */
    data class Request(val id: Long, val name: String)

    /** The pending offer, observable so a page already composed reacts to a fresh one. */
    var request by mutableStateOf<Request?>(null)
        private set

    private var nextId = 0L
    private var consumedId = 0L

    @Synchronized
    fun offer(name: String) {
        request = Request(++nextId, name)
    }

    /** The offered name for [id] if it is still the pending, unconsumed offer; consumes it then. */
    @Synchronized
    fun take(id: Long): String? = request?.takeIf { it.id == id && id != consumedId }?.also { consumedId = id }?.name
}

/** The draft a pending handoff request names, consumed by its id; null when there is none (any more). */
internal fun draftPreviewFor(
    handoff: SkillDraftHandoff,
    drafts: List<SkillDrafts.Draft>,
): SkillDrafts.Draft? =
    handoff.request?.let { pending ->
        handoff.take(pending.id)?.let { name -> drafts.firstOrNull { it.name == name } }
    }
