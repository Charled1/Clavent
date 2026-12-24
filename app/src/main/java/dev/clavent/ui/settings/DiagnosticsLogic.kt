package dev.clavent.ui.settings

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import dev.clavent.R
import dev.clavent.diag.DiagLog
import dev.clavent.selfadb.PrivilegedBackendChoice
import dev.clavent.selfadb.SelfAdbState
import dev.clavent.shizuku.ShizukuState
import java.io.File

/** One parsed diagnostics-log line: the "MM-dd HH:mm:ss" stamp, its bracket tag and the message. */
data class DiagLine(
    val time: String,
    val tag: String,
    val message: String,
)

/** Parses one [dev.clavent.diag.DiagLog] line ("12-13 14:22:01 [engine] started"); null when it has no tag. */
fun parseDiagLine(line: String): DiagLine? {
    val match = DIAG_LINE.matchEntire(line.trim()) ?: return null
    return DiagLine(match.groupValues[1], match.groupValues[2], match.groupValues[DIAG_MESSAGE_GROUP])
}

private const val DIAG_MESSAGE_GROUP = 3

private val DIAG_LINE = Regex("""^(\d{2}-\d{2} \d{2}:\d{2}:\d{2}) \[([^\]]+)] (.*)$""")

/** How a way to the phone stands: works, waits for something, is simply off, or failed. */
enum class DiagPillTone { SUCCESS, WARN, NEUTRAL, ERROR }

/** Shizuku's layer status: its words (a string resource) and their tone. */
fun shizukuLayerStatus(state: ShizukuState): Pair<Int, DiagPillTone> =
    when (state) {
        ShizukuState.READY -> R.string.diag_layer_connected to DiagPillTone.SUCCESS
        ShizukuState.NO_PERMISSION -> R.string.diag_shizuku_ask to DiagPillTone.WARN
        ShizukuState.NOT_RUNNING -> R.string.diag_shizuku_down to DiagPillTone.WARN
        ShizukuState.UNSUPPORTED -> R.string.diag_shizuku_old to DiagPillTone.NEUTRAL
    }

/** The own-ADB backup layer's status; an unpaired link the user chose as backup waits in amber. */
fun selfAdbLayerStatus(
    state: SelfAdbState,
    includesSelfAdb: Boolean,
): Pair<Int, DiagPillTone> =
    when (state) {
        SelfAdbState.PAIRED -> R.string.diag_layer_connected to DiagPillTone.SUCCESS
        SelfAdbState.PAIRING -> R.string.setup_selfadb_status_pairing to DiagPillTone.WARN
        SelfAdbState.FAILED -> R.string.setup_selfadb_status_failed to DiagPillTone.ERROR
        SelfAdbState.UNSUPPORTED -> R.string.setup_selfadb_status_unsupported to DiagPillTone.NEUTRAL
        SelfAdbState.UNPAIRED ->
            if (includesSelfAdb) {
                R.string.diag_layer_selfadb_waiting to DiagPillTone.WARN
            } else {
                R.string.setup_selfadb_status_unpaired to DiagPillTone.NEUTRAL
            }
    }

/** Whether the privileged-backend choice includes the own-ADB backup link at all. */
fun backendIncludesSelfAdb(choice: PrivilegedBackendChoice): Boolean = choice.includesSelfAdb

/** An on/off layer's word and tone. */
fun onOffLayerStatus(on: Boolean): Pair<Int, DiagPillTone> =
    if (on) R.string.notify_on to DiagPillTone.SUCCESS else R.string.notify_off to DiagPillTone.NEUTRAL

/** Stable palette slot for a log tag, so the same tag keeps its colour down the log. */
fun diagTagColorIndex(tag: String): Int = (tag.hashCode() and Int.MAX_VALUE) % TAG_COLORS

private const val TAG_COLORS = 4

private const val REPORT_TAIL_CHARS = 40_000

/** The copyable/shareable diagnostics report text (device summary, engine files, log tail). */
internal fun buildReport(context: Context): String =
    buildString {
        appendLine(context.getString(R.string.diag_report_title))
        append(DiagLog.deviceSummary(context))
        val listenerOn = NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
        appendLine("Notification listener: $listenerOn")
        dev.clavent.diag.DiagRuntime.lines(
            listOf(
                File(context.filesDir, "engine"),
                File(context.filesDir, "dsh-home"),
                File(context.applicationInfo.nativeLibraryDir, "libdshengine.so"),
            ),
        ).forEach(::appendLine)
        appendLine("--- log ---")
        append(DiagLog.read().takeLast(REPORT_TAIL_CHARS))
    }
