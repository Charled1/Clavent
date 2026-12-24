package dev.clavent.memory

/** What tapping a search hit on the Memory page does (D.15). */
sealed interface HitAction {
    data class OpenMemory(val id: String) : HitAction

    data class OpenList(val id: String) : HitAction

    /** Screens and summaries have nowhere to go: the hit shows its full text. */
    data object Expand : HitAction
}

fun hitAction(hit: SavedHit): HitAction =
    when {
        hit.kind == SavedKind.MEMORY && hit.id != null -> HitAction.OpenMemory(hit.id)
        hit.kind == SavedKind.LIST && hit.id != null -> HitAction.OpenList(hit.id)
        else -> HitAction.Expand
    }

/** One id handed from one screen to the next (e.g. the list a search hit opens), taken once. */
class PendingOpen {
    private var pending: String? = null

    @Synchronized
    fun offer(id: String) {
        pending = id
    }

    @Synchronized
    fun take(): String? = pending.also { pending = null }
}
