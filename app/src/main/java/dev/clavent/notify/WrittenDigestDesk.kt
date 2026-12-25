package dev.clavent.notify

import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MainMoneyLabels
import dev.clavent.diag.DiagLog
import dev.clavent.futures.digestState
import dev.clavent.health.HealthMetric
import dev.clavent.health.HealthToday
import dev.clavent.memory.DigestSlot
import dev.clavent.memory.FileWrittenDigestStore
import dev.clavent.memory.WrittenDigest
import dev.clavent.memory.WrittenDigestEntry
import dev.clavent.memory.WrittenDigestInputs
import dev.clavent.memory.WrittenDigestLabels
import dev.clavent.ui.chat.backgroundCards
import dev.clavent.ui.chat.briefLines
import dev.clavent.ui.home.TodayHealthLabels
import dev.clavent.ui.home.taskFireTime
import dev.clavent.ui.home.todayEventRows
import dev.clavent.ui.home.todayEvents
import dev.clavent.ui.home.todayHealthStats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/** The written morning and evening digest: when it is due, what goes into it, and where it is kept. */
class WrittenDigestDesk(private val app: ClaventApp) {
    /** Written digests (filesDir/written-digest): the latest entry feeds Today's card and the slot schedule. */
    val store by lazy {
        FileWrittenDigestStore(File(app.filesDir, "written-digest"))
    }

    private val notifier by lazy { WrittenDigestNotifier(app) }

    /**
     * Writes the morning/evening digest when a slot is due (WrittenDigestSchedule: off slots and already-sent
     * slots never fire). The model's part goes through the normal one-shot route after the daily provider
     * budget (takeProactiveRequest); health and the screen summary are appended locally (no setting allows
     * sending health data to a model). Delivers a content-free notification; Today shows the card.
     */
    suspend fun writeIfDue(): Boolean {
        val now = ZonedDateTime.now(ZoneId.systemDefault())
        val slot =
            if (app.hold.held) {
                null
            } else {
                dev.clavent.memory.WrittenDigestSchedule.dueSlot(
                    now,
                    app.settings.digest.morningTimeOrNull(),
                    app.settings.digest.eveningTimeOrNull(),
                    store.lastSent(),
                )
            }
        return if (slot == null) {
            false
        } else {
            write(now, slot)
        }
    }

    private suspend fun write(
        now: ZonedDateTime,
        slot: DigestSlot,
    ): Boolean {
        val inputs = inputs(now.toLocalDate(), slot, now.zone)
        val labels = labels()
        val result =
            WrittenDigest.generate(
                inputs,
                labels,
                useModel = true,
            ) { prompt ->
                if (app.settings.takeProactiveRequest(now.toLocalDate())) {
                    val run = app.tasks.oneShot(prompt, null, app.light())
                    run.ok to run.text
                } else {
                    false to ""
                }
            }
        val through = System.currentTimeMillis()
        val local =
            withContext(Dispatchers.IO) {
                val after = store.latest()?.createdAt ?: now.minusDays(1).toInstant().toEpochMilli()
                briefLines(
                    backgroundCards(
                        app.tasks.runHistory.value,
                        app.proactiveFeed.cards.value,
                        app.tasks.tasks.value,
                    ),
                    after,
                    through,
                )
            }
        val entry =
            WrittenDigestEntry.of(
                now.toLocalDate(),
                slot,
                through,
                listOf(result.text, local).filter(String::isNotBlank).joinToString("\n\n"),
                result.usedModel,
            ).copy(
                sourceTitles =
                    buildList {
                        WrittenDigest.sections(inputs, labels).forEach { add(it.title) }
                        if (local.isNotBlank()) add(app.getString(R.string.field_background))
                    },
            )
        val written =
            runCatching {
                withContext(Dispatchers.IO) { store.write(entry) }
            }.isSuccess
        if (written) notifier.post(slot)
        // Slot and outcome only, never the digest text (rule 6).
        DiagLog.log("digest", "slot=$slot model=${result.usedModel} stored=$written")
        return written
    }

    /** The digest's local data for [date]/[slot]: calendar, due tasks, budget, health, futures, yesterday's note. */
    private suspend fun inputs(
        date: LocalDate,
        slot: DigestSlot,
        zone: ZoneId,
    ): WrittenDigestInputs {
        val calendar =
            runCatching { todayEvents(app, date, zone) }.getOrNull()?.let { events ->
                todayEventRows(events, zone).map { row -> "${row.time} ${row.title}" }
            }
        val dueTasks =
            runCatching { app.tasks.tasks.value }.getOrDefault(emptyList())
                .filter { it.enabled }
                .mapNotNull { task ->
                    taskFireTime(task, date)?.let { time -> time to task.name }
                }
                .sortedWith(compareBy({ it.first }, { it.second }))
                .map { (time, name) -> "$time $name" }
        val budget =
            runCatching { app.budgetDesk.today.get() }.getOrNull()?.takeIf { it.known }?.let { pool ->
                app.getString(
                    R.string.digest_budget_line,
                    MainMoneyLabels.amount(pool.todayLeft, app.mainMoneyPrefs.hideAmounts.value),
                )
            }
        val healthDays =
            runCatching {
                if (HealthMetric.entries.any { app.healthPrefs.tracked(it) }) {
                    HealthToday.read(app.health, app.healthPrefs, System.currentTimeMillis())
                } else {
                    null
                }
            }.getOrNull()
        val health =
            healthDays?.let { days ->
                todayHealthStats(
                    days,
                    System.currentTimeMillis(),
                    zone,
                    app.resources.configuration.locales[0],
                    healthLabels(),
                ).map { app.getString(R.string.digest_health_line, it.label, it.value) }
            }
        val screen =
            if (app.settings.memoryEnabled.value) {
                runCatching {
                    withContext(Dispatchers.IO) {
                        app.digest.digests.read(date.minusDays(1))
                    }
                }.getOrNull()?.let { WrittenDigest.summaryBody(it) }
            } else {
                null
            }
        return WrittenDigestInputs(
            date = date,
            slot = slot,
            calendar = calendar,
            tasks = dueTasks,
            budget = budget,
            health = health,
            futures = futuresLine(),
            screenSummary = screen,
        )
    }

    /** The futures section: open count and today's paper/real result; null without positions or the futures setup. */
    private suspend fun futuresLine(): String? {
        if (app.mainMoneyPrefs.hideAmounts.value) return null
        val state =
            try {
                if (!app.futuresSettings.hasCredentials() && !app.futuresSettings.scanEnabled.value) return null
                digestState(
                    app.futures.store.positions(),
                    app.futures.client.contextId(),
                    app.futuresSettings.paperResetAt.value,
                    System.currentTimeMillis(),
                ) ?: return null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return null
            }
        return run {
            val fmt = { v: Double -> String.format(Locale.ROOT, "%+.2f", v) }
            app.getString(
                R.string.digest_futures_line,
                state.openPositions.size,
                fmt(state.paperPnlToday),
                fmt(state.realPnlToday),
            )
        }
    }

    private fun labels(): WrittenDigestLabels =
        WrittenDigestLabels(
            headingCalendar = app.getString(R.string.digest_sec_calendar),
            headingTasks = app.getString(R.string.digest_sec_tasks),
            headingBudget = app.getString(R.string.digest_sec_budget),
            headingHealth = app.getString(R.string.digest_sec_health),
            headingFutures = app.getString(R.string.digest_sec_futures),
            headingScreen = app.getString(R.string.digest_sec_screen),
            emptyCalendar = app.getString(R.string.digest_empty_calendar),
            emptyTasks = app.getString(R.string.digest_empty_tasks),
            modelInstruction = app.getString(R.string.digest_model_instruction),
        )

    private fun healthLabels(): TodayHealthLabels =
        TodayHealthLabels(
            steps = app.getString(R.string.health_metric_steps),
            sleep = app.getString(R.string.health_metric_sleep),
            water = app.getString(R.string.health_metric_water),
            sleepHm = app.getString(R.string.today_sleep_hm),
            waterL = app.getString(R.string.today_water_l),
            waterMl = app.getString(R.string.today_water_ml),
        )
}
