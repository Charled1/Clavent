package dev.clavent.mind

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.BatteryManager
import android.os.PowerManager
import dev.clavent.ClaventApp
import dev.clavent.assistant.SuggestionRules
import dev.clavent.diag.DiagLog
import dev.clavent.futures.Kind
import dev.clavent.health.HealthMetric
import dev.clavent.health.HealthToday
import dev.clavent.health.KeystoreFieldCipher
import dev.clavent.notify.QuietHours
import dev.clavent.proactive.CardSource
import dev.clavent.proactive.NotifyLimit
import dev.clavent.proactive.ProactiveCard
import dev.clavent.proactive.ProactiveNotifier
import dev.clavent.proactive.R
import dev.clavent.proactive.Route
import dev.clavent.signal.Area
import dev.clavent.signal.BalanceNow
import dev.clavent.signal.Better
import dev.clavent.signal.DaySeries
import dev.clavent.signal.EventRecord
import dev.clavent.signal.Evidence
import dev.clavent.signal.Finding
import dev.clavent.signal.Measure
import dev.clavent.signal.Mind
import dev.clavent.signal.MindInputs
import dev.clavent.signal.MindMemory
import dev.clavent.signal.MindSettings
import dev.clavent.signal.MindStore
import dev.clavent.signal.MindWords
import dev.clavent.signal.Moment
import dev.clavent.signal.Share
import dev.clavent.signal.Watched
import dev.clavent.tools.calendar.CalEvent
import dev.clavent.tools.calendar.CalendarTool
import dev.clavent.tools.system.UsageSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

/** Proaktif's second mind on this phone's stores (ADR-0100). */
class MindHost(
    private val app: ClaventApp,
    private val notifier: ProactiveNotifier,
    /** Notifications sent today and the note that one more went out; shared with the other Proaktif cards. */
    private val sentToday: () -> Int,
    private val markSent: (String) -> Unit,
) {
    private val cipher = KeystoreFieldCipher()
    val store = MindStore(File(app.filesDir, DIR), cipher::encrypt, cipher::decrypt)
    val words = MindWords({ app.resources.configuration.locales[0] }) { id, args -> app.getString(id, *args.toTypedArray()) }
    val settings: MindSettings =
        object : MindSettings {
            override fun enabled() = app.settings.proactiveEnabled.value

            override fun night() = app.settings.mindNight.value

            override fun setNight(on: Boolean) = app.settings.setMindNight(on)

            override fun dayWakes() = app.settings.mindDayWakes.value

            override fun setDayWakes(n: Int) = app.settings.setMindDayWakes(n)

            override fun shares() = app.settings.mindShares.value

            override fun goalTurns() = app.settings.goals.perDay.value

            override fun setGoalTurns(n: Int) = app.settings.goals.setPerDay(n)

            override fun nightTools() = app.settings.ownToolsPerWeek.value

            override fun setNightTools(n: Int) = app.settings.setOwnToolsPerWeek(n)
        }

    private val mind =
        Mind(
            store,
            inputs = { memory -> withContext(Dispatchers.IO) { read(memory) } },
            shares = { app.settings.mindShares.value },
            moment = ::moment,
            ask = ::ask,
            words = words,
            announce = ::announce,
        )

    init {
        app.scope.launch(Dispatchers.IO) { store.open() }
    }

    private val _looking = MutableStateFlow(false)

    /** A look the user asked for is running. */
    val looking: StateFlow<Boolean> = _looking

    @Volatile private var beat: Job? = null

    /** The heartbeat's nudge: never waits for the model, and never starts a second look beside a running one. */
    fun beat() {
        if (!app.settings.proactiveEnabled.value || beat?.isActive == true) return
        beat = app.scope.launch(Dispatchers.IO) { guarded(manual = false) }
    }

    /** "Şimdi bak". */
    fun lookNow() {
        if (!app.settings.proactiveEnabled.value || !_looking.compareAndSet(expect = false, update = true)) return
        app.scope.launch(Dispatchers.IO) {
            try {
                guarded(manual = true)
            } finally {
                _looking.value = false
            }
        }
    }

    private suspend fun guarded(manual: Boolean) {
        try {
            mind.tick(manual)
        } catch (stopped: CancellationException) {
            throw stopped
        } catch (e: Exception) {
            DiagLog.error(TAG, "look failed", e)
        }
    }

    fun answer(
        id: String,
        used: Boolean,
    ) = mind.answer(id, used)

    /** Switching an area takes effect on what is already on the screen too. */
    fun setShare(
        area: Area,
        share: Share,
    ) {
        val old = app.settings.mindShares.value[area]
        app.settings.setMindShare(area, share)
        if (share == Share.OFF || (old == Share.MODEL && share == Share.PHONE)) mind.forget(area)
    }

    private fun moment(): Moment {
        val prefs = app.getSharedPreferences(QuietHours.PREFS, Context.MODE_PRIVATE)
        return Moment(
            held = app.hold.held,
            charging = app.getSystemService(BatteryManager::class.java)?.isCharging == true,
            idle = app.getSystemService(PowerManager::class.java)?.isInteractive == false,
            quiet = QuietHours.active(prefs),
            nightOn = app.settings.mindNight.value,
            dayLimit = app.settings.mindDayWakes.value,
        )
    }

    /** By night the main model thinks, by day the light one; both under Proaktif's daily request limit. */
    private suspend fun ask(
        prompt: String,
        night: Boolean,
    ): String? {
        if (!app.settings.takeProactiveRequest()) return null
        val result = app.tasks.oneShot(prompt, null, if (night) null else app.light())
        return result.text.takeIf { result.ok && it.isNotBlank() }
    }

    /** Quiet hours only put it off; an open screen or a full day's limit settles it without a notification. */
    private fun announce(f: Finding): Boolean = tell("mind:${f.id}", app.getString(R.string.mind_notify))

    /** A line without content; a tap opens Proaktif or [destination]. False: not now, ask again. */
    fun tell(
        id: String,
        line: String,
        destination: String = ProactiveNotifier.DESTINATION,
    ): Boolean {
        val prefs = app.getSharedPreferences(QuietHours.PREFS, Context.MODE_PRIVATE)
        if (app.hold.held || QuietHours.active(prefs)) return false
        if (!NotifyLimit.allow(sentToday(), app.settings.proactiveNotifyLimit.value, false, app.showing)) return true
        val card = ProactiveCard(id, CardSource.RULE, KIND, "", "", null, System.currentTimeMillis(), Route.NOTIFY)
        if (notifier.post(card, line, destination)) markSent(card.id)
        return true
    }

    private suspend fun read(memory: MindMemory): Pair<MindInputs, MindMemory> {
        val today = LocalDate.now()
        val zone = ZoneId.systemDefault()
        val on = app.settings.mindShares.value.filterValues { it != Share.OFF }.keys
        val watched = mutableListOf<Watched>()
        val records = mutableMapOf<String, List<Evidence>>()
        var balance: BalanceNow? = null
        var kept = memory
        var events = emptyList<EventRecord>()
        // One broken store leaves its area out of this look, never the whole look.
        if (Area.BUDGET in on) part("budget") { balance = budget(today, watched, records) }
        if (Area.FUTURES in on) part("futures") { watched += paper(today) }
        if (Area.HEALTH in on) part("health") { watched += health(zone) }
        if (Area.CALENDAR in on) {
            part("calendar") {
                calendar(today, zone)?.let { (series, next) ->
                    watched += Watched(Area.CALENDAR, series, name(R.string.mind_name_meetings), Measure.HOURS, Better.EITHER)
                    events = next
                }
            }
        }
        if (Area.MESSAGES in on) {
            part("messages") {
                val all = app.notificationLog.recent(Instant.now(), MindSources.DAYS * 24)
                val series = MindSources.messages(all, SuggestionRules.MESSAGING_PACKAGES, today, zone)
                watched += Watched(Area.MESSAGES, series, name(R.string.mind_name_messages), Measure.COUNT, Better.EITHER)
            }
        }
        if (Area.SCREEN in on) {
            part("screen") {
                kept = memory.remember(SCREEN, screenMinutes(today, zone, memory.kept[SCREEN].orEmpty().map { it.day }.toSet()), today)
                val series = DaySeries(SCREEN, kept.kept[SCREEN].orEmpty().associate { it.day to it.value }, adds = true)
                watched += Watched(Area.SCREEN, series, name(R.string.mind_name_screen), Measure.MINUTES, Better.LESS)
            }
        }
        val inputs =
            MindInputs(today, watched.filter { it.series.values.isNotEmpty() }, balance, events, records, LocalDateTime.now()) { until ->
                if (Area.BUDGET in on) closing(until) else null
            }
        return inputs to kept
    }

    private fun name(id: Int) = app.getString(id)

    private inline fun part(
        name: String,
        read: () -> Unit,
    ) {
        try {
            read()
        } catch (stopped: CancellationException) {
            throw stopped
        } catch (e: Exception) {
            DiagLog.error(TAG, "$name not read", e)
        }
    }

    private fun budget(
        today: LocalDate,
        watched: MutableList<Watched>,
        records: MutableMap<String, List<Evidence>>,
    ): BalanceNow? {
        val ym = YearMonth.from(today)
        val entries = (0L..2L).flatMap { app.budgetStore.read(ym.minusMonths(it)).entries }.distinctBy { it.id to it }
        val total = MindSources.spending(entries, today)
        if (total.values.isEmpty()) return null
        watched += Watched(Area.BUDGET, total, name(R.string.mind_name_spend), Measure.LIRA, Better.LESS)
        records[total.key] = MindSources.spendRecords(entries, null)
        for ((category, series) in MindSources.categories(entries, today)) {
            watched += Watched(Area.BUDGET, series, category, Measure.LIRA, Better.LESS, part = true)
            records[series.key] = MindSources.spendRecords(entries, category)
        }
        val pool = app.budgetDesk.poolReader.read(ym, today).takeIf { it.known } ?: return null
        val until = pool.cycle?.next?.minusDays(1) ?: ym.atEndOfMonth()
        return BalanceNow(pool.balance / KURUS, total, MindSources.payments(pool.dues), until)
    }

    /** What the user really had at the end of that day, the fund's gain included. */
    private fun closing(until: LocalDate): Double? = runCatching { app.money.book.balanceAt(until)?.let { it / KURUS } }.getOrNull()

    private suspend fun paper(today: LocalDate): Watched {
        val series =
            MindSources.paper(
                app.futures.store.positions(Kind.PAPER, open = false),
                app.futures.client.contextId(),
                app.futuresSettings.paperResetAt.value,
                today,
            )
        return Watched(Area.FUTURES, series, name(R.string.mind_name_paper), Measure.USDT, Better.MORE)
    }

    private suspend fun health(zone: ZoneId): List<Watched> {
        val now = System.currentTimeMillis()
        val from = now - MindSources.DAYS * DAY_MS
        return HEALTH.filter { app.healthPrefs.tracked(it.metric) }.map { h ->
            val rows = app.health.between(h.metric, from, now)
            Watched(Area.HEALTH, MindSources.totals(h.metric.key, rows, zone, h.scale, h.adds), name(h.name), h.measure, Better.MORE)
        }
    }

    private fun calendar(
        today: LocalDate,
        zone: ZoneId,
    ): Pair<DaySeries, List<EventRecord>>? {
        val tool = CalendarTool(app)
        // A week at a time: one query returns at most a page of events.
        val from = today.minusDays(MindSources.DAYS)
        val all = mutableSetOf<CalEvent>()
        for (week in generateSequence(from) { it.plusDays(7) }.takeWhile { it <= today }) {
            all += tool.between(week.atStartOfDay(zone).toInstant(), week.plusDays(7).atStartOfDay(zone).toInstant()) ?: return null
        }
        val until = today.plusDays(AGENDA_DAYS).atStartOfDay(zone).toInstant()
        val next = tool.between(today.atStartOfDay(zone).toInstant(), until).orEmpty()
        return MindSources.meetings(all.toList(), today, zone) to MindSources.records(next, zone).filter { it.start.toLocalDate() >= today }
    }

    /** Minutes in front of each app by day; Android keeps about a week, so finished days are kept by the mind. */
    private fun screenMinutes(
        today: LocalDate,
        zone: ZoneId,
        known: Set<LocalDate>,
    ): Map<LocalDate, Double> {
        val usm = app.getSystemService(UsageStatsManager::class.java) ?: return emptyMap()
        val now = System.currentTimeMillis()
        // Yesterday is read again: the look that stored it may have come before midnight.
        return (0L..SCREEN_DAYS).filter { it < 2 || today.minusDays(it) !in known }.mapNotNull { back ->
            val day = today.minusDays(back)
            val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
            val end = minOf(now, day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
            val stream = usm.queryEvents(start, end)
            val event = UsageEvents.Event()
            val seen = mutableListOf<UsageSummary.Ev>()
            while (stream.hasNextEvent()) {
                stream.getNextEvent(event)
                seen += UsageSummary.Ev(event.packageName, event.eventType, event.timeStamp)
            }
            val ms = UsageSummary.foreground(seen, start, end).values.sumOf { it.first }
            // No event at all is a day Android has forgotten, not a day without the phone.
            if (seen.isEmpty()) null else day to ms / MINUTE_MS
        }.toMap()
    }

    private class HealthRow(
        val metric: HealthMetric,
        val name: Int,
        val measure: Measure,
        val scale: Double = 1.0,
        val adds: Boolean = true,
    )

    companion object {
        /** The folder under `filesDir` it shares with the other Proaktif cards. */
        const val DIR = "proactive"
        private const val KIND = "mind"
        private const val SCREEN = "screen"
        private const val KURUS = 100.0
        private const val DAY_MS = 86_400_000L
        private const val MINUTE_MS = 60_000.0
        private const val TAG = "mind"
        private const val AGENDA_DAYS = 8L
        private const val SCREEN_DAYS = 6L
        private val HEALTH =
            listOf(
                HealthRow(HealthMetric.SLEEP, R.string.mind_name_sleep, Measure.MINUTES, adds = false),
                HealthRow(HealthMetric.STEPS, R.string.mind_name_steps, Measure.COUNT),
                HealthRow(HealthMetric.WATER, R.string.mind_name_water, Measure.GLASSES, scale = 1 / HealthToday.GLASS_ML),
            )
    }
}
