package dev.clavent

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

/** Restart the grace period on a new owner or display. Once release begins, finish restoring audio. */
internal suspend fun releaseIdleScreen(
    active: StateFlow<Boolean>,
    display: StateFlow<Int?>,
    release: suspend (Int) -> Boolean,
) {
    combine(active, display) { busy, id -> id?.takeIf { !busy && it > 0 } }
        .distinctUntilChanged()
        .collectLatest { idle ->
            if (idle == null) return@collectLatest
            for (wait in listOf(900L, 2_000L, 5_000L)) {
                delay(wait)
                if (active.value || display.value != idle) break
                if (withContext(NonCancellable) { release(idle) }) break
            }
        }
}
