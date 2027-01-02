package dev.clavent.usage

import dev.clavent.diag.DiagLog
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What one model did over some days. */
data class ModelUse(
    val model: String,
    val turns: Int,
    val tokens: Long,
)

/**
 * Per-turn usage in a small JSON file (M-8, PLAN §12): what the settings screen shows and nothing more.
 * Kept for two weeks; never leaves the phone. A broken file is moved aside like the other stores (PLAN §14 Y2).
 */
class UsageStore(private val file: File) {
    @Serializable
    data class Entry(
        val at: Long,
        val engine: String,
        val model: String,
        val cost: Double?,
        val tokens: Long,
        val provider: String = "",
    )

    private val json =
        Json {
            ignoreUnknownKeys = true
            prettyPrint = true
        }

    private fun load(): List<Entry> {
        if (!file.exists()) return emptyList()
        return runCatching { json.decodeFromString<List<Entry>>(file.readText()) }.getOrElse {
            runCatching { file.renameTo(File(file.parentFile, file.name + ".bak")) }
            DiagLog.error("usage", "${file.name} unreadable; kept as ${file.name}.bak", it)
            emptyList()
        }
    }

    @Synchronized
    fun recentCosts(): Map<Pair<String, String>, Double> =
        load().filter { it.at >= System.currentTimeMillis() - KEEP_MS }
            .groupBy { it.provider to it.model }
            .mapNotNull { (route, records) ->
                val recent = records.takeLast(20)
                val prices = recent.mapNotNull { it.cost?.takeIf { amount -> amount.isFinite() && amount >= 0 } }
                if (prices.size == recent.size) route to prices.average() else null
            }.toMap()

    @Synchronized
    fun add(entry: Entry) {
        val pruned =
            (load() + entry)
                .filter { it.at >= System.currentTimeMillis() - KEEP_MS }
                .takeLast(MAX)
        file.parentFile?.mkdirs()
        // G1/D9: write to a sibling tmp and move it over the live file atomically, so a
        // crash mid-write cannot tear the two weeks of usage into the .bak recovery path.
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.encodeToString(pruned))
        try {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /** (turns, tokens) of one calendar day; tokens are the quota-relevant number. */
    @Synchronized
    fun day(day: LocalDate): Pair<Int, Long> {
        val of = load().filter { it.day() == day }
        return of.size to of.sumOf { it.tokens }
    }

    /** What the services said this day cost, in dollars; null when none of them said. */
    @Synchronized
    fun dayCost(day: LocalDate): Double? = load().filter { it.day() == day }.mapNotNull { it.cost }.takeIf { it.isNotEmpty() }?.sum()

    /** (requests, tokens) of one calendar day for one provider; "" provider never matches a real id. */
    @Synchronized
    fun dayProvider(
        day: LocalDate,
        provider: String,
    ): Pair<Int, Long> {
        val of = load().filter { it.provider == provider && it.day() == day }
        return of.size to of.sumOf { it.tokens }
    }

    /** The last [n] days, oldest first, so the settings row can show a small history. */
    @Synchronized
    fun lastDays(n: Int): List<Pair<LocalDate, Pair<Int, Long>>> {
        val today = LocalDate.now()
        val byDay = load().groupBy { it.day() }
        return (n - 1 downTo 0).map { back ->
            val day = today.minusDays(back.toLong())
            val of = byDay[day].orEmpty()
            day to (of.size to of.sumOf { it.tokens })
        }
    }

    /** Which model the last [n] days went to, the one with most tokens first. */
    @Synchronized
    fun models(n: Int): List<ModelUse> {
        val first = LocalDate.now().minusDays(n - 1L)
        return load().filter { it.day() >= first }.groupBy { it.model }
            .map { (model, of) -> ModelUse(model, of.size, of.sumOf { it.tokens }) }
            .sortedWith(compareByDescending<ModelUse> { it.tokens }.thenByDescending { it.turns })
    }

    private fun Entry.day(): LocalDate = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()

    companion object {
        /** Days kept, and so the longest window one can ask for. */
        const val KEEP_DAYS = 14
        private const val KEEP_MS = KEEP_DAYS * 24L * 3_600_000
        private const val MAX = 2000
    }
}
