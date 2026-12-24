package dev.clavent.assistant

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Spec 2026-12-06 (B): what the sheet says it sees — the app and its window title. The model gets only the app line
 * (as the quick chat does); the screen's text is read by screen_read, which wraps it as untrusted.
 */
object AssistContext {
    const val TITLE_MAX = 60

    data class Ctx(
        val app: String,
        val title: String?,
    )

    fun from(
        appLabel: String?,
        windowTitle: String?,
    ): Ctx? {
        val app = appLabel?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val title =
            windowTitle?.trim()?.takeIf { it.isNotEmpty() && it != app }
                ?.let { if (it.length > TITLE_MAX) it.take(TITLE_MAX) + "…" else it }
        return Ctx(app, title)
    }

    /** One assistant session at a time: the session writes, the sheet reads. */
    object Holder {
        private val _ctx = MutableStateFlow<Ctx?>(null)
        val ctx: StateFlow<Ctx?> = _ctx

        @Volatile var locked: Boolean = false

        /** The app in front, for its learned ideas (never sent to the model). */
        @Volatile var pkg: String? = null

        fun start(locked: Boolean) {
            this.locked = locked
            pkg = null
            _ctx.value = null
        }

        fun set(
            c: Ctx?,
            app: String? = null,
        ) {
            pkg = app
            _ctx.value = c
        }
    }
}

/** The sheet's three chips: "summarize this screen" first, then the app's own learned ideas. */
object AssistChips {
    fun pick(
        appIdeas: List<String>,
        summarize: String,
    ): List<String> = (listOf(summarize) + appIdeas).distinct().take(3)
}
