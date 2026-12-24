package dev.clavent.policy

import dev.clavent.diag.DiagLog
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.time.LocalDate

/** Why a screen look/action was refused, as counted on Diagnostics (A9). Counts only, never content. */
enum class ScreenCounterRefusal(val auditName: String) {
    SECURE_WINDOW("secure"),
    APP_ACCESS_OFF("off"),
    LOCKED("locked"),
    FINANCE("finance"),
    BUDGET("budget"),
    BUSY("busy"),
}

/** The gate refusal in counter words (A9): one reason per refusal, shown by reason on Diagnostics. */
fun ScreenRefusal.counterReason(): ScreenCounterRefusal =
    when (this) {
        ScreenRefusal.SECURE_WINDOW -> ScreenCounterRefusal.SECURE_WINDOW
        ScreenRefusal.APP_ACCESS_OFF -> ScreenCounterRefusal.APP_ACCESS_OFF
        ScreenRefusal.LOCKED -> ScreenCounterRefusal.LOCKED
    }

/** One day of screen-assistant counters: looks, actions, redactions, bytes sent and refusals by reason. */
@Serializable
data class ScreenDayCounters(
    var looks: Int = 0,
    var actions: Int = 0,
    var redactions: Int = 0,
    var bytes: Long = 0,
    var refusedSecure: Int = 0,
    var refusedOff: Int = 0,
    var refusedLocked: Int = 0,
    var refusedFinance: Int = 0,
    var refusedBudget: Int = 0,
    var refusedBusy: Int = 0,
) {
    /** Every refusal of the day, whatever the reason. */
    val refusalsTotal: Int
        get() =
            refusedSecure + refusedOff + refusedLocked + refusedFinance + refusedBudget + refusedBusy
}

/** Store shape: `yyyy-MM-dd -> counters`. */
@Serializable
data class ScreenCounterData(
    val days: MutableMap<String, ScreenDayCounters> = mutableMapOf(),
)

/**
 * A9 counters for the screen assistant: daily looks, actions, redactions and refusals by reason.
 * Counts and sizes only — screen text, instructions and targets never enter this store.
 * Persisted as `screen-counters.json` under the directory passed to [attach] (first attach wins);
 * days beyond [RETENTION_DAYS] are pruned on every record, and a corrupt file is preserved aside
 * while counting restarts empty.
 */
object ScreenCounters {
    const val RETENTION_DAYS = 14

    private const val FILE_NAME = "screen-counters.json"
    private const val TAG = "screen-counters"

    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

    private val lock = Any()
    private var file: File? = null
    private var data = ScreenCounterData()

    /** Loads the persisted counters from [dir] once; later attaches are no-ops. */
    fun attach(dir: File) {
        synchronized(lock) {
            if (file != null) return
            file = File(dir, FILE_NAME)
            data = loadLocked(file ?: return)
        }
    }

    /** One allowed look: [bytes] is the redacted text size that was sent, [redactions] what the gate hid. */
    fun recordLook(
        day: LocalDate = LocalDate.now(),
        redactions: Int,
        bytes: Int,
    ) {
        synchronized(lock) {
            val counters = bucketLocked(day)
            counters.looks++
            counters.redactions += redactions.coerceAtLeast(0)
            counters.bytes += bytes.coerceAtLeast(0).toLong()
            saveLocked()
        }
    }

    /** One allowed screen-changing action; [redactions] counts items the bubble preview had hidden. */
    fun recordAction(
        day: LocalDate = LocalDate.now(),
        redactions: Int = 0,
    ) {
        synchronized(lock) {
            val counters = bucketLocked(day)
            counters.actions++
            counters.redactions += redactions.coerceAtLeast(0)
            saveLocked()
        }
    }

    /** One refusal, counted under its [reason] only. */
    fun recordRefusal(
        day: LocalDate = LocalDate.now(),
        reason: ScreenCounterRefusal,
    ) {
        synchronized(lock) {
            val counters = bucketLocked(day)
            when (reason) {
                ScreenCounterRefusal.SECURE_WINDOW -> counters.refusedSecure++
                ScreenCounterRefusal.APP_ACCESS_OFF -> counters.refusedOff++
                ScreenCounterRefusal.LOCKED -> counters.refusedLocked++
                ScreenCounterRefusal.FINANCE -> counters.refusedFinance++
                ScreenCounterRefusal.BUDGET -> counters.refusedBudget++
                ScreenCounterRefusal.BUSY -> counters.refusedBusy++
            }
            saveLocked()
        }
    }

    /** A copy of [day]'s counters (all zeros when nothing was recorded that day). */
    fun snapshot(day: LocalDate = LocalDate.now()): ScreenDayCounters =
        synchronized(lock) { data.days[day.toString()]?.copy() ?: ScreenDayCounters() }

    /** Test seam: forgets the file and every count so the next attach starts clean. */
    internal fun resetForTest() {
        synchronized(lock) {
            file = null
            data = ScreenCounterData()
        }
    }

    private fun bucketLocked(day: LocalDate): ScreenDayCounters {
        pruneLocked(day)
        return data.days.getOrPut(day.toString()) { ScreenDayCounters() }
    }

    private fun pruneLocked(today: LocalDate) {
        val cutoff = today.minusDays(RETENTION_DAYS.toLong())
        val stale =
            data.days.keys.filter { key ->
                runCatching { LocalDate.parse(key).isBefore(cutoff) }.getOrDefault(true)
            }
        stale.forEach { data.days.remove(it) }
    }

    private fun loadLocked(target: File): ScreenCounterData {
        if (!target.exists()) return ScreenCounterData()
        return try {
            json.decodeFromString<ScreenCounterData>(target.readText())
        } catch (e: SerializationException) {
            DiagLog.error(TAG, "screen counters file corrupt; preserved aside, counting restarts", e)
            val preserved = File(target.parentFile, "${target.name}.corrupt-${System.currentTimeMillis()}")
            runCatching { target.renameTo(preserved) }
            ScreenCounterData()
        } catch (e: IOException) {
            DiagLog.error(TAG, "screen counters file unreadable (IO); counting restarts", e)
            ScreenCounterData()
        }
    }

    private fun saveLocked() {
        val target = file ?: return
        runCatching {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, ".${target.name}.tmp")
            tmp.writeText(json.encodeToString(data))
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }
}
