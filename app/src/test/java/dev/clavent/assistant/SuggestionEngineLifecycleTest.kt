package dev.clavent.assistant

import dev.clavent.tools.notify.NotificationEntry
import dev.clavent.tools.notify.NotificationStore
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger

/**
 * G-7 (O12): the engine's scope is tied to the keep-alive service. [SuggestionEngine.stop] frees it — nothing runs
 * afterwards — and [SuggestionEngine.start] brings both the scope and the notification collector back, because
 * START_STICKY can restart the service inside the same, still-alive process.
 */
class SuggestionEngineLifecycleTest {
    private var saved: Set<String> = emptySet()

    private fun dismissals() = DismissStore(load = { saved }, save = { saved = it }, today = { LocalDate.now() })

    private fun engine(
        store: NotificationStore,
        published: AtomicInteger,
    ) = SuggestionEngine(
        store,
        hasTodayNotes = { false },
        digestDoneToday = { false },
        automationCount = { 0 },
        dismissals = dismissals(),
        onPublish = { published.incrementAndGet() },
    )

    /** The engine works on real IO threads, so the test polls for its output with a deadline. */
    private fun await(cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!cond() && System.currentTimeMillis() < deadline) Thread.sleep(20)
        check(cond()) { "timed out waiting for the engine" }
    }

    @Test fun stop_frees_the_scope_no_refresh_runs_after_it() {
        val published = AtomicInteger(0)
        val e = engine(NotificationStore(), published)
        e.refresh()
        await { published.get() > 0 }
        e.stop()
        e.refresh()
        Thread.sleep(400)
        assertEquals(1, published.get())
    }

    @Test fun start_revives_the_scope_and_the_notification_collector() {
        val store = NotificationStore()
        val published = AtomicInteger(0)
        val e = engine(store, published)
        e.stop()
        e.start()
        // A SharedFlow without replay: keep trying until the revived collector is subscribed and catches one.
        var n = 0
        await {
            if (published.get() == 0) {
                n++
                store.add(NotificationEntry("k$n", "pkg", "t", "x", System.currentTimeMillis()))
                Thread.sleep(50)
            }
            published.get() > 0
        }
    }
}
