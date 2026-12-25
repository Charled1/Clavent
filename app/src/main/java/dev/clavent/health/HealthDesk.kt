package dev.clavent.health

import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.health.db.RoomHealthBook
import dev.clavent.health.db.RoomHealthRepo
import dev.clavent.health.ui.NormalWidget
import dev.clavent.signal.Area
import dev.clavent.signal.Share
import dev.clavent.ui.nav.Destination
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

private const val WATER_SETTLE_MS = 300L

/** The health area's stores, reminders and looks, wired to each other. */
class HealthDesk(private val app: ClaventApp) {
    /** A trial's notification asks the Health screen for its page. */
    val trialOpen = MutableStateFlow(false)

    /** A reminder asks the Health screen for this measurement's page. */
    val metricOpen = MutableStateFlow<HealthMetric?>(null)

    /** Which test names the user said are one (ADR-0113). */
    val labAnswers by lazy { LabAnswerStore(app, KeystoreFieldCipher()) }

    private val db get() = app.databases.health

    val prefs = SharedHealthPrefs(app)

    /** The rows of dangerous readings (ADR-0113). */
    val danger = SharedDangerStore(app)
    private val alerts = HealthAlertNotifier(app)

    /** Readings: their own health.db, values encrypted with a Keystore key of their own (ADR-0045). */
    val repo: HealthRepo =
        AlertingHealthRepo(
            RoomHealthRepo(
                { db.dao() },
                KeystoreFieldCipher(),
            ),
            prefs,
            DangerWatch(danger, say = alerts::danger, quiet = alerts::quiet),
            alerts::post,
        )

    /** Medicines, doses, entries and labs (ADR-0045 slices 2-5), same health.db. */
    val book =
        RoomHealthBook(
            { db.bookDao() },
            KeystoreFieldCipher(),
        )
    val medicines = MedNotifier(app, book)

    /** The water questions and the home screen part (ADR-0099). */
    val water =
        WaterNotifier(
            app,
            WaterDesk(
                repo,
                prefs,
                SharedWaterStore(app),
                evening = { WaterPlan.evening(WaterNotifier.quietStart(app)) },
            ),
        )

    /** The measuring week's reminders (ADR-0113). */
    val week =
        WeekNotifier(
            app,
            WeekDesk(repo, prefs, SharedWeekStore(app), rest = { trials.desk.running()?.setup?.outcome == TrialOutcome.PRESSURE }),
        )

    /** The small trials and their reminders (ADR-0113 slice 7). */
    val trials: TrialNotifier =
        TrialNotifier(
            app,
            TrialDesk(
                repo,
                prefs,
                SharedTrialStore(app, KeystoreFieldCipher()),
                weekAsks = { week.desk.look() is WeekAsk.Measure },
            ),
        )

    /** The way through the watch's own app (ADR-0113 slice 5). */
    val watch = WatchDesk(repo, prefs, SharedWatchStore(app, KeystoreFieldCipher()))

    /** The weekly look at what goes together (ADR-0113 slice 6). */
    val finder =
        HealthFinder(
            repo,
            book,
            prefs::tracked,
            SharedFoundStore(app, KeystoreFieldCipher()),
            say = ::sayFound,
        )

    fun start() {
        app.scope.launch(Dispatchers.IO) { medicines.refresh() }
        // Water written anywhere (screen, chat, home screen) takes the question away; collecting starts with one refresh.
        app.scope.launch(Dispatchers.IO) {
            combine(repo.changes(), prefs.version) { rows, switches -> rows to switches }
                .collectLatest {
                    delay(WATER_SETTLE_MS)
                    water.refresh()
                    week.refresh()
                    trials.refresh()
                    finder.refresh()
                    NormalWidget.refresh(app, repo, prefs::tracked)
                }
        }
    }

    /** What the weekly look settled goes through Proaktif's own switches and daily limit; the line says nothing about health values. */
    private fun sayFound(): Boolean {
        val open = app.settings.proactiveEnabled.value && app.settings.mindShares.value[Area.HEALTH] != Share.OFF
        if (!open) return true
        return app.tell("health-found", app.getString(R.string.health_found_notify), Destination.HEALTH.name)
    }
}
