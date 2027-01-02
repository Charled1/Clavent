package dev.clavent.pc

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import dev.clavent.R
import dev.clavent.mcp.AndroidDeviceGuard
import dev.clavent.policy.Approvals
import dev.clavent.policy.Decision
import dev.clavent.policy.PolicyEngine
import dev.clavent.policy.TaskCalls
import dev.clavent.selfadb.PrivilegedShells
import dev.clavent.shizuku.ShizukuShell
import dev.clavent.tools.apps.InstalledApps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest

enum class TrialStep { ACCESS, FETCH, ASK, INSTALL, LOOK, WELL, FELL, NO_LINE, NO_SHELL, REFUSED, OURS, GONE }

data class TrialNow(
    val id: String,
    val step: TrialStep,
    val percent: Int = 0,
)

/** What an app under trial is, read from its file. */
internal object PcAppRules {
    private val name = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")

    /** Never Clavent itself, and only a name that is safe inside a command. */
    fun allowed(pkg: String?): Boolean = pkg != null && name.matches(pkg) && pkg != "dev.clavent" && pkg != "dev.clavent.yeni" && pkg != "dev.claudephone"

    /** The crash of this app alone out of the crash log; other apps' lines stay on the phone. */
    fun crash(
        log: String,
        pkg: String,
    ): String {
        val lines = log.lines()
        val at = lines.indexOfLast { "Process: $pkg," in it }
        if (at < 0) return ""
        return lines.drop(at).take(CRASH_LINES).joinToString("\n") { it.substringAfter("AndroidRuntime: ") }.take(CRASH_MOST)
    }

    private const val CRASH_LINES = 14
    private const val CRASH_MOST = 1_500
}

internal object PcTrials {
    fun gone(
        state: PcState,
        id: String,
    ): Boolean = state.pair == null || (!state.away && state.view?.trials?.none { it.id == id } == true)

    /** The answer, or null when the offer goes away first; the card is taken back with it. */
    suspend fun whileOffered(
        state: Flow<PcState>,
        id: String,
        ask: suspend () -> Boolean,
    ): Boolean? =
        coroutineScope {
            val said = async { ask() }
            val left = async { state.first { gone(it, id) } }
            select {
                said.onAwait { it }
                left.onAwait { null }
            }.also {
                said.cancel()
                left.cancel()
            }
        }
}

/**
 * Tries an app the computer built (PLAN-PC 15): fetched piece by piece, checked against the computer's own sum, installed
 * only after the user's card, opened, and its picture sent back.
 */
class PcApps(
    private val context: Context,
    private val desk: PcDesk,
    private val approvals: Approvals,
) {
    private val now = MutableStateFlow<TrialNow?>(null)
    val state: StateFlow<TrialNow?> = now

    suspend fun run(trial: PcTrial) {
        val there = now.value
        if (there?.step in BUSY) return
        say(trial, TrialStep.ACCESS)
        if (!ready() && !(asked() && ready())) return say(trial, TrialStep.NO_SHELL)
        if (!trial.mine && desk.trial(trial.id, true) != PcWord.DONE) return say(trial, TrialStep.NO_LINE)
        val file = File(context.getExternalFilesDir(null), "pc-deneme.apk")
        try {
            if (!fetch(trial, file)) return say(trial, TrialStep.NO_LINE)
            check(trial, file)
        } catch (_: IOException) {
            say(trial, TrialStep.NO_LINE)
        } finally {
            withContext(Dispatchers.IO) { file.delete() }
        }
    }

    private suspend fun check(
        trial: PcTrial,
        file: File,
    ) {
        val info = withContext(Dispatchers.IO) { context.packageManager.getPackageArchiveInfo(file.absolutePath, 0) }
        val pkg = info?.packageName
        if (pkg == null || !PcAppRules.allowed(pkg)) {
            desk.shot(trial.id, false, if (pkg == null) "The file is not an Android app." else "Clavent itself is not replaced this way.", "")
            return say(trial, TrialStep.OURS)
        }
        say(trial, TrialStep.ASK)
        val label =
            info.applicationInfo?.let {
                // A name is read from the file itself only when told where the file is.
                it.sourceDir = file.absolutePath
                it.publicSourceDir = file.absolutePath
                runCatching { it.loadLabel(context.packageManager).toString().take(LABEL_MOST) }.getOrNull()
            } ?: pkg
        val asks = context.getString(R.string.pc_trial_card, label, pkg)
        val engine = PolicyEngine(AndroidDeviceGuard(context, InstalledApps(context)), approvals)
        // The agent at the computer waits as long as it takes; only its leaving takes the card back.
        val yes = untilGone(trial) { withContext(TaskCalls.UserOnly() + TaskCalls.Patient()) { engine.check(PcTrialTool(asks, context.getString(R.string.pc_trial_verb))) } is Decision.Allow }
        if (yes == null) return say(trial, TrialStep.GONE)
        if (!yes) {
            desk.shot(trial.id, false, "The user did not allow the install.", "")
            return say(trial, TrialStep.REFUSED)
        }
        say(trial, TrialStep.INSTALL)
        val put = PrivilegedShells.exec("cat '${file.absolutePath}' | pm install -r -t -S ${file.length()}", INSTALL_MS)
        if ("Success" !in put.output) {
            desk.shot(trial.id, false, "Install failed: ${put.output.trim().take(ERROR_MOST)}", "")
            return say(trial, TrialStep.FELL)
        }
        look(trial, pkg)
    }

    /** What [ask] says, or null once the computer no longer offers the app: its agent ended, or took the question back. */
    private suspend fun untilGone(
        trial: PcTrial,
        ask: suspend () -> Boolean,
    ): Boolean? {
        val said = PcTrials.whileOffered(desk.state, trial.id, ask) ?: return null
        // With the page closed nobody looked in the meantime.
        if (said) desk.look()
        return said.takeUnless { said && PcTrials.gone(desk.state.value, trial.id) }
    }

    private suspend fun look(
        trial: PcTrial,
        pkg: String,
    ) {
        say(trial, TrialStep.LOOK)
        val open = context.packageManager.getLaunchIntentForPackage(pkg)
        if (open == null) {
            desk.shot(trial.id, false, "It has no screen to open.", "")
            return say(trial, TrialStep.FELL)
        }
        PrivilegedShells.exec("logcat -b crash -c", SHELL_MS)
        withContext(Dispatchers.Main) { context.startActivity(open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) }
        delay(SETTLE_MS)
        val crash = PcAppRules.crash(PrivilegedShells.exec("logcat -b crash -d -t 200", SHELL_MS).output, pkg)
        val alive = crash.isEmpty() && PrivilegedShells.exec("pidof $pkg", SHELL_MS).output.isNotBlank()
        // Only the app's own screen is sent: not what came over it, and not ours.
        val front = alive && PrivilegedShells.exec("dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'", SHELL_MS).output.contains("$pkg/")
        val png = if (front) picture() else ""
        desk.shot(
            trial.id,
            alive,
            crash.ifEmpty {
                if (!alive) {
                    "It closed by itself."
                } else if (png.isEmpty()) {
                    "Another screen was in front, so there is no picture."
                } else {
                    ""
                }
            },
            png,
        )
        say(trial, if (alive) TrialStep.WELL else TrialStep.FELL)
    }

    private suspend fun picture(): String {
        val file = File(context.getExternalFilesDir(null), "pc-deneme.png")
        PrivilegedShells.exec("screencap -p '${file.absolutePath}'", SHELL_MS)
        return withContext(Dispatchers.IO) {
            val whole = BitmapFactory.decodeFile(file.absolutePath)
            file.delete()
            whole?.let(::small).orEmpty()
        }
    }

    /** Small enough for one message, with words still readable. */
    private fun small(whole: Bitmap): String {
        for (width in WIDTHS) {
            val out = ByteArrayOutputStream()
            Bitmap.createScaledBitmap(whole, width, whole.height * width / whole.width, true).compress(Bitmap.CompressFormat.PNG, PNG_BEST, out)
            if (out.size() <= PICTURE_MOST) return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }
        return ""
    }

    private suspend fun fetch(
        trial: PcTrial,
        file: File,
    ): Boolean =
        withContext(Dispatchers.IO) {
            val sum = MessageDigest.getInstance("SHA-256")
            var at = 0L
            file.outputStream().use { out ->
                while (at < trial.size) {
                    say(trial, TrialStep.FETCH, (at * PERCENT / trial.size).toInt())
                    val piece = (1..TRIES).firstNotNullOfOrNull { desk.piece(trial.id, at) }?.let { Base64.decode(it, Base64.DEFAULT) }
                    if (piece == null || piece.isEmpty() || at + piece.size > trial.size) return@withContext false
                    out.write(piece)
                    sum.update(piece)
                    at += piece.size
                }
            }
            sum.digest().hex() == trial.print
        }

    /** The user left the page: how the last try ended was read. */
    fun seen() {
        now.update { if (it?.step in BUSY) it else null }
    }

    private suspend fun ready() = runCatching { PrivilegedShells.exec("id", SHELL_MS).output.contains("uid=") }.getOrDefault(false)

    /** The one missing thing may be the user's yes in Shizuku: asked here, where they wanted it, instead of sending them to settings. */
    private suspend fun asked() = PrivilegedShells.choice().allowsShizuku && runCatching { ShizukuShell.askPermission() }.getOrDefault(false)

    private fun say(
        trial: PcTrial,
        step: TrialStep,
        percent: Int = 0,
    ) {
        now.value = TrialNow(trial.id, step, percent)
    }

    private companion object {
        val BUSY = setOf(TrialStep.ACCESS, TrialStep.FETCH, TrialStep.ASK, TrialStep.INSTALL, TrialStep.LOOK)
        val WIDTHS = listOf(720, 540, 360)
        const val PICTURE_MOST = 600_000
        const val PNG_BEST = 100
        const val PERCENT = 100
        const val LABEL_MOST = 60
        const val TRIES = 3
        const val SETTLE_MS = 5_000L
        const val SHELL_MS = 10_000L
        const val INSTALL_MS = 180_000L
        const val ERROR_MOST = 400
    }
}
