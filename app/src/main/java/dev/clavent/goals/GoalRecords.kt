package dev.clavent.goals

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Environment
import android.provider.MediaStore
import dev.clavent.assistant.SuggestionRules
import dev.clavent.budget.GoalMath
import dev.clavent.budget.MainMoneyService
import dev.clavent.health.HealthMetric
import dev.clavent.health.HealthPrefs
import dev.clavent.health.HealthRepo
import dev.clavent.mind.MindSources
import dev.clavent.money.Categories
import dev.clavent.money.MoneyBook
import dev.clavent.signal.Area
import dev.clavent.signal.DayValue
import dev.clavent.tools.calendar.CalEvent
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The meters' numbers from the areas' own services, so a goal can never show another number than the area's screen does
 * (ADR-0106). Reads only. An area the user switched off in Proaktif is not read here either.
 */
class GoalRecords(
    private val money: MainMoneyService,
    private val book: MoneyBook,
    private val health: HealthRepo,
    private val prefs: HealthPrefs,
    private val open: (Area) -> Boolean,
    private val count: (String) -> Int?,
    private val events: (Instant, Instant) -> List<CalEvent>?,
    private val games: suspend (String) -> List<LocalDate>?,
    private val today: () -> LocalDate = LocalDate::now,
    private val zone: ZoneId = ZoneId.systemDefault(),
) : GoalSources {
    override suspend fun saving(id: Long): SavingNow? {
        if (!open(Area.BUDGET)) return null
        val goals = money.data.goals()
        val plan = money.snapshot().goals.firstOrNull { it.view.goal.id == id } ?: return null
        val own = plan.view.goal
        // A holding's value on past days is not kept, so a goal that rests on one, or waits behind one, has no past to show.
        val priced = goals.any { it.assetId != null && it.priority <= own.priority }
        val day = today()
        val history =
            if (priced) {
                emptyList()
            } else {
                book.balances(day.minusDays(HISTORY), day.minusDays(1)).map { (d, balance) ->
                    DayValue(d, GoalMath.allocate(balance, goals) { null }.first.first { it.goal.id == id }.saved.toDouble())
                }
            }
        return SavingNow(plan.view.saved, own.target, own.due, history)
    }

    override suspend fun category(name: String): CategoryNow? {
        if (!open(Area.BUDGET)) return null
        val day = today()
        val view = book.view(day)
        val key = SuggestionRules.fold(name.trim())
        val use = view.categories.firstOrNull { SuggestionRules.fold(it.name.trim()) == key } ?: return null
        val perDay = Categories.daily(view.entries, use.name, day.minusDays(HISTORY), day).map { DayValue(it.key, it.value.toDouble()) }
        return CategoryNow(use.spent, use.limit, view.cycle.start, view.cycle.next, perDay)
    }

    override suspend fun days(
        metric: String,
        from: LocalDate,
    ): DayRecords? {
        val m = HealthMetric.byKey(metric)?.takeIf { open(Area.HEALTH) && prefs.tracked(it) } ?: return null
        val adds = m != HealthMetric.SLEEP
        val rows = health.between(m, from.atStartOfDay(zone).toInstant().toEpochMilli(), System.currentTimeMillis())
        return DayRecords(prefs.goal(m), MindSources.totals(m.key, rows, zone, adds = adds).values, adds)
    }

    override suspend fun left(what: String): Int? = count(what)

    override suspend fun planned(words: String): List<LocalDate>? {
        if (!open(Area.CALENDAR)) return null
        val key = SuggestionRules.fold(words.trim()).takeIf { it.isNotEmpty() } ?: return null
        val from = today().atStartOfDay(zone)
        // A query returns one page of events, so the half year is read a month at a time.
        val all =
            (0L until AHEAD_MONTHS).flatMap { i ->
                events(from.plusMonths(i).toInstant(), from.plusMonths(i + 1).toInstant()) ?: return null
            }
        return all.filter { key in SuggestionRules.fold(it.title) }.map { Instant.ofEpochMilli(it.begin).atZone(zone).toLocalDate() }
            .filter { it >= today() }.distinct().sorted()
    }

    override suspend fun matches(team: String): List<LocalDate>? = games(team)

    companion object {
        private const val HISTORY = 180L
        private const val AHEAD_MONTHS = 6L

        /** What [MeterKind.PHONE_LEFT] can count. */
        val COUNTED = listOf("photos", "screenshots", "downloads")

        fun count(
            context: Context,
            what: String,
        ): Int? {
            if (context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) return null
            if (what == "downloads") {
                return Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).listFiles()?.count { it.isFile && !it.isHidden }
            }
            val (where, args) =
                when (what) {
                    "photos" -> null to null
                    "screenshots" -> "${MediaStore.MediaColumns.BUCKET_DISPLAY_NAME} = ?" to arrayOf("Screenshots")
                    else -> return null
                }
            return context.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.MediaColumns._ID), where, args, null)
                ?.use { it.count }
        }
    }
}
