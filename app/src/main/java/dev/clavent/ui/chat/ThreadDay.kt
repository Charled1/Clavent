package dev.clavent.ui.chat

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.automation.TaskOrigin
import dev.clavent.automation.TaskRunState
import dev.clavent.budget.ui.MainMoneyLabels
import dev.clavent.futures.digestState
import dev.clavent.health.HealthMetric
import dev.clavent.health.HealthToday
import dev.clavent.memory.DigestSlot
import dev.clavent.notify.QuietHours
import dev.clavent.sports.Sport
import dev.clavent.ui.mind.MindLook
import dev.clavent.ui.mind.MindSaying
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.rememberResumeCount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

internal data class ThreadDay(
    val date: LocalDate = LocalDate.now(),
    /** Proaktif's one suggestion of the moment (ADR-0100). */
    val hint: String? = null,
    val digest: String? = null,
    val digestTime: Long = 0L,
    val quiet: Boolean = false,
    val timeline: List<ThreadEvent> = emptyList(),
    val waiting: List<BackgroundCard> = emptyList(),
    val areas: Set<Destination> = emptySet(),
    val steps: Long? = null,
    val goal: Double? = null,
    val sleep: String? = null,
    val spent: String? = null,
    val pnl: String? = null,
    val active: Int = 0,
) {
    val midnight: Long get() = date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    val hasHealth: Boolean get() = steps != null || sleep != null
    val hasMoney: Boolean get() = spent != null || pnl != null
    val hasBrief: Boolean get() =
        !quiet && (hint != null || hasHealth || hasMoney || digest != null || waiting.isNotEmpty() || timeline.isNotEmpty())
}

private const val REFRESH_MS = 60_000L
private const val HOUR = 60

@Composable
internal fun rememberThreadDay(app: ClaventApp): ThreadDay {
    val resumed = rememberResumeCount()
    val hidden by app.mainMoneyPrefs.hideAmounts.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val day by produceState(ThreadDay(), lifecycle, resumed, hidden) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            withContext(Dispatchers.IO) {
                val snapshots =
                    flow {
                        while (true) {
                            emit(readThreadDay(app))
                            delay(REFRESH_MS)
                        }
                    }
                val jobsEnabled = app.settings.agentJobsEnabled
                combine(snapshots, app.tasks.tasks, app.tasks.runHistory, jobsEnabled) { data, tasks, runs, jobs ->
                    val enabled = tasks.filter { jobs || !TaskOrigin.isAgent(it) }
                    val timeline = threadTimeline(enabled, runs, LocalDateTime.now(), ZoneId.systemDefault())
                    val active = runs.count { it.state == TaskRunState.RUNNING || it.state == TaskRunState.QUEUED }
                    data.copy(timeline = timeline, active = active)
                }.collect { value = it }
            }
        }
    }
    val shown = day.copy(hint = rememberSaying(app, hidden)?.title)
    return if (hidden) shown.copy(spent = null, pnl = null, digest = null, digestTime = 0L) else shown
}

/** Proaktif's one suggestion of the moment, while the user has Proaktif on. */
@Composable
internal fun rememberSaying(
    app: ClaventApp,
    hidden: Boolean,
): MindSaying? {
    val proactive by app.settings.proactiveEnabled.collectAsState()
    val memory by app.mind.store.state.collectAsState()
    return remember(memory, hidden, proactive) {
        memory.view?.best?.takeIf { proactive }?.let { MindLook(app.mind.words, hidden).saying(it, memory) }
    }
}

private suspend fun readThreadDay(app: ClaventApp): ThreadDay {
    val date = LocalDate.now()
    val zone = ZoneId.systemDefault()
    val now = System.currentTimeMillis()
    val pool = runCatching { app.budgetDesk.today.get() }.getOrNull()?.takeIf { it.known }
    val days = runCatching { HealthToday.read(app.health, app.healthPrefs, now) }.getOrDefault(emptyList())

    fun total(metric: HealthMetric) =
        days.firstOrNull { it.metric == metric }
            ?.week?.takeIf { week ->
                week.any { Instant.ofEpochMilli(it.takenAt).atZone(zone).toLocalDate() == date }
            }?.let { HealthToday.todayTotal(it, now, zone) }

    val areas = enabledAreas(app, pool != null)
    val quiet = QuietHours.active(app.getSharedPreferences(QuietHours.PREFS, Context.MODE_PRIVATE))
    val hidden = app.mainMoneyPrefs.hideAmounts.value
    val entry = if (quiet || hidden) null else app.writtenDigest.store.forSlot(date, DigestSlot.MORNING)
    val pnl =
        if (Destination.FUTURES in areas && !hidden) {
            runCatching {
                digestState(
                    app.futures.store.positions(),
                    app.futures.client.contextId(),
                    app.futuresSettings.paperResetAt.value,
                    now,
                )?.let { String.format(Locale.ROOT, "%+.2f", it.paperPnlToday) }
            }.getOrNull()
        } else {
            null
        }
    return ThreadDay(
        date = date,
        digest = entry?.text?.takeIf(String::isNotBlank),
        digestTime = entry?.createdAt ?: 0L,
        quiet = quiet,
        areas = areas,
        steps = total(HealthMetric.STEPS)?.toLong(),
        goal = app.healthPrefs.goal(HealthMetric.STEPS)?.takeIf { it > 0 },
        sleep =
            total(HealthMetric.SLEEP)?.toInt()?.let { app.getString(R.string.today_sleep_hm, it / HOUR, it % HOUR) },
        spent = pool?.let { MainMoneyLabels.amount(it.todaySpent, hidden) },
        pnl = pnl,
    )
}

private fun enabledAreas(
    app: ClaventApp,
    budget: Boolean,
): Set<Destination> =
    buildSet {
        if (budget) add(Destination.BUDGET)
        if (HealthMetric.entries.any(app.healthPrefs::tracked)) add(Destination.HEALTH)
        if (Sport.entries.any(app.sports.prefs::enabled)) add(Destination.SPORTS)
        if (app.futuresSettings.hasCredentials() || app.futuresSettings.scanEnabled.value) add(Destination.FUTURES)
    }
