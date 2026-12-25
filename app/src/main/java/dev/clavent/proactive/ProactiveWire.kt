package dev.clavent.proactive

import android.content.Context.MODE_PRIVATE
import android.content.Intent
import android.net.Uri
import dev.clavent.ClaventApp
import dev.clavent.MainActivity
import dev.clavent.R
import dev.clavent.assistant.DismissStore
import dev.clavent.assistant.SuggestionRules
import dev.clavent.diag.DiagLog
import dev.clavent.mind.MindHost
import dev.clavent.notify.QuietHours
import dev.clavent.tools.notify.NotificationStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate
import java.time.YearMonth

/** The Proactive feed, its gate and the loops that feed it (İş 6). */
internal class ProactiveWire(private val app: ClaventApp) {
    val feed = ProactiveFeed(File(app.filesDir, "proactive"))
    private val notifier =
        ProactiveNotifier(
            app,
            openIntent = { ctx, dest ->
                Intent(ctx, MainActivity::class.java)
                    .apply { if ("://" in dest) setData(Uri.parse(dest)) else putExtra(MainActivity.EXTRA_TAB, dest) }
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            iconRes = R.drawable.ic_stat_clavent,
        )
    private val store = NotificationStore.shared
    private val quietPrefs = app.getSharedPreferences("settings", MODE_PRIVATE)
    private val sent =
        DismissStore(app.settings::proactiveSent, app.settings::setProactiveSent, { LocalDate.now() })
    val mindHost = MindHost(app, notifier, { sent.todayIds().size }, sent::dismiss)
    val engine =
        ProactiveEngine(
            feed = feed,
            gate = app.proactiveGate,
            text = ProactiveText { id, args -> app.getString(id, *args.toTypedArray()) },
            notifier = notifier::post,
            inputs =
                ProactiveInputs(
                    // Orion t10: its own reminders are in the store for notif_read, never a proactive input.
                    notifications = { store.recent(NOTIFICATION_WINDOW).filter { it.packageName != app.packageName } },
                    isPosted = store::isPosted,
                    dialers = SuggestionRules.DIALER_PACKAGES,
                    month = { app.budgetStore.read(YearMonth.now()) },
                    pool = { app.budgetDesk.poolReader.read(YearMonth.now(), LocalDate.now()) },
                    equity = {
                        val keyed = app.futuresSettings.hasCredentials()
                        if (keyed) app.futuresDesk.sync.sync().equity else null
                    },
                    monthSavingShown = app.settings::proactiveMonthSavingShown,
                    setMonthSavingShown = app.settings::setProactiveMonthSavingShown,
                    lastEquity = app.settings::proactiveLastEquity,
                    setLastEquity = app.settings::setProactiveLastEquity,
                ),
            enabled = { app.settings.proactiveEnabled.value },
            sources = { app.settings.proactiveSources.value },
            limit = { app.settings.proactiveNotifyLimit.value },
            quiet = { QuietHours.active(quietPrefs) },
            appShowing = { app.showing },
            sent = sent,
            apps = { app.settings.proactiveApps.value ?: emptySet() },
        )

    fun start() {
        app.tasks.onFeedResult = { task, result -> app.scope.launch(Dispatchers.IO) { engine.onTaskResult(task, result) } }
        // Unread chats need time to pass with no new notification, so the light run also has its own clock.
        app.scope.launch(Dispatchers.IO) {
            var lastHeavy = 0L
            while (true) {
                if (!app.settings.proactiveEnabled.value || app.hold.held) {
                    app.settings.proactiveEnabled.first { it }
                    app.hold.awaitOpen()
                    continue
                }
                runCatching { engine.runLight() }.onFailure { DiagLog.error("proactive", "light", it) }
                if (System.currentTimeMillis() - lastHeavy >= HEAVY_EVERY_MS) {
                    runCatching { engine.runHeavy() }.onFailure { DiagLog.error("proactive", "heavy", it) }
                    runCatching { app.habits.engine.runOnce() }.onFailure { DiagLog.error("proactive", "habits", it) }
                    lastHeavy = System.currentTimeMillis()
                }
                delay(LIGHT_EVERY_MS)
            }
        }
        @OptIn(FlowPreview::class)
        app.scope.launch(Dispatchers.IO) {
            store.posted.debounce(POSTED_DEBOUNCE_MS).collect {
                if (app.hold.held) return@collect
                runCatching { engine.runLight() }.onFailure { e -> DiagLog.error("proactive", "posted", e) }
            }
        }
    }

    private companion object {
        const val NOTIFICATION_WINDOW = 200
        const val LIGHT_EVERY_MS = 10 * 60 * 1000L
        const val HEAVY_EVERY_MS = 60 * 60 * 1000L
        const val POSTED_DEBOUNCE_MS = 30_000L
    }
}
