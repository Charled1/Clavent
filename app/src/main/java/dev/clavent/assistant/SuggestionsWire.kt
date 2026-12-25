package dev.clavent.assistant

import android.os.SystemClock
import dev.clavent.ClaventApp
import dev.clavent.quick.ClaventWidget
import dev.clavent.tools.notify.NotificationStore
import java.time.LocalDate

/** The suggestion engine with its notices, its memory of what was waved away and the model's layer. */
internal fun wireSuggestions(app: ClaventApp): SuggestionEngine {
    val dismissStore =
        DismissStore(app.settings::dismissedSuggestions, app.settings::setDismissedSuggestions, {
            LocalDate.now()
        })
    val notifier =
        SuggestionNotifier(
            app,
            // Proactive notifies the same moments; with it on, these stay quiet so nothing comes twice (İş 6 §5.4).
            enabled = { app.settings.suggestionNotifications.value && !app.settings.proactiveEnabled.value },
            sent =
                DismissStore(app.settings::notifiedSuggestions, app.settings::setNotifiedSuggestions, {
                    LocalDate.now()
                }),
            seen =
                DismissStore(
                    app.settings::seenSuggestions,
                    app.settings::setSeenSuggestions,
                    { LocalDate.now() },
                ),
            isDismissed = dismissStore::isDismissed,
            showing = { app.suggestions.emptyChatVisible },
        )
    return SuggestionEngine(
        NotificationStore.shared,
        hasTodayNotes = CachedValue(60_000, SystemClock::elapsedRealtime) {
            app.memory.store.read(LocalDate.now()).isNotEmpty()
        }::get,
        digestDoneToday = CachedValue(60_000, SystemClock::elapsedRealtime) {
            app.digest.digests.has(LocalDate.now())
        }::get,
        automationCount = { app.tasks.tasks.value.size },
        dismissals = dismissStore,
        bankBills = app.bankBills,
        budget = { app.budgetDesk.signal.get() },
        learnEvents = app.settings::suggestionEvents,
        saveLearnEvents = app.settings::setSuggestionEvents,
        claudeLayer =
            ClaudeLayer(
                enabled = { true },
                notes = { app.memory.store.read(LocalDate.now()) },
                appLabel = { app.installedApps.label(it) ?: it },
                ask = { app.tasks.oneShot(it, null, app.light()).let { r -> r.ok to r.text } },
                loadCache = { app.settings.claudeSuggestions() to app.settings.claudeSuggestionsAt() },
                saveCache = app.settings::setClaventSuggestions,
            ),
        onPublish = {
            notifier.onPublish(it)
            ClaventWidget.refresh(app, it.firstOrNull())
        },
    )
}
