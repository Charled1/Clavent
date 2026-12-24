package dev.clavent.selfadb

import android.os.Build
import dev.clavent.diag.DiagLog
import dev.clavent.shizuku.PrivilegedShell
import dev.clavent.shizuku.ShellResult
import dev.clavent.shizuku.ShizukuShell
import dev.clavent.shizuku.ShizukuState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

enum class ShellTransport { SHIZUKU, SELF_ADB, NONE }

/**
 * Which privileged shell the user picked (Phone control settings): Shizuku only, Clavent's own ADB
 * link only, or both with Shizuku first (the default, ADR-0063's original behaviour). This chooses
 * the transport only; the Hardline and approval checks before it are the same on every path.
 */
enum class PrivilegedBackendChoice(
    val allowsShizuku: Boolean,
    val includesSelfAdb: Boolean,
) {
    SHIZUKU_ONLY(allowsShizuku = true, includesSelfAdb = false),
    SELF_ADB_ONLY(allowsShizuku = false, includesSelfAdb = true),
    BOTH_SHIZUKU_FIRST(allowsShizuku = true, includesSelfAdb = true),
}

/**
 * Fallback selection (ADR-0063, user decision 1): by default Shizuku stays the preferred shell and
 * self-ADB is used only when Shizuku is not ready; below Android 12 (API 31) self-ADB does not exist
 * at all. The user's [PrivilegedBackendChoice] narrows it further: SHIZUKU_ONLY never uses self-ADB,
 * and SELF_ADB_ONLY never touches Shizuku — not even to refresh it.
 */
object PrivilegedShells {
    private const val MIN_SDK = 31

    @Volatile private var choiceProvider: () -> PrivilegedBackendChoice = { PrivilegedBackendChoice.BOTH_SHIZUKU_FIRST }

    /** Wires the persisted backend choice (from the Application, reading AppSettings); until then both are allowed. */
    fun configure(choiceProvider: () -> PrivilegedBackendChoice) {
        this.choiceProvider = choiceProvider
    }

    /** The backend choice currently in effect; a provider that fails to read falls back to both (Shizuku first). */
    fun choice(): PrivilegedBackendChoice {
        return runCatching { choiceProvider() }.getOrDefault(PrivilegedBackendChoice.BOTH_SHIZUKU_FIRST)
    }

    fun isSupported(sdkInt: Int): Boolean = sdkInt >= MIN_SDK

    fun select(
        sdkInt: Int,
        shizukuReady: Boolean,
        selfAdbPaired: Boolean,
        selfAdbEnabled: Boolean = true,
        choice: PrivilegedBackendChoice = PrivilegedBackendChoice.BOTH_SHIZUKU_FIRST,
    ): ShellTransport =
        when {
            choice.allowsShizuku && shizukuReady -> ShellTransport.SHIZUKU
            choice.includesSelfAdb && isSupported(sdkInt) && selfAdbPaired && selfAdbEnabled -> ShellTransport.SELF_ADB
            else -> ShellTransport.NONE
        }

    fun current(): ShellTransport {
        val selected = choice()
        val ready =
            selected.allowsShizuku &&
                runCatching { ShizukuShell.refresh() == ShizukuState.READY }.getOrDefault(false)
        return select(Build.VERSION.SDK_INT, ready, SelfAdbLink.paired, SelfAdbLink.isEnabled, selected)
    }

    suspend fun exec(
        cmd: String,
        timeoutMs: Long = 30_000,
    ): ShellResult =
        when (current()) {
            ShellTransport.SHIZUKU -> ShizukuShell.exec(cmd, timeoutMs)
            ShellTransport.SELF_ADB -> SelfAdbLink.shell.exec(cmd, timeoutMs)
            ShellTransport.NONE -> ShellResult(-1, "no privileged shell available")
        }
}

/**
 * The self-ADB [PrivilegedShell]: one shell stream per command over the loopback link, serialized by a
 * mutex. The device exit code is read back from a marker line appended to the command so the tool layer
 * keeps the same ShellResult shape as the Shizuku path. Commands were already Hardline/Policy checked by
 * the caller; this class only enforces the ADR-0063 size bounds.
 */
class AdbWirelessShell(
    private val connectionProvider: suspend () -> AdbConnection,
) : PrivilegedShell {
    private val mutex = Mutex()

    override suspend fun exec(
        cmd: String,
        timeoutMs: Long,
    ): ShellResult =
        mutex.withLock {
            withContext(Dispatchers.IO) { execLocked(cmd, timeoutMs) }
        }

    private suspend fun execLocked(
        cmd: String,
        timeoutMs: Long,
    ): ShellResult =
        if (cmd.toByteArray(Charsets.UTF_8).size > MAX_COMMAND_BYTES) {
            ShellResult(-1, "command too long for the wireless shell")
        } else {
            exchange(cmd, timeoutMs)
        }

    private suspend fun exchange(
        cmd: String,
        timeoutMs: Long,
    ): ShellResult {
        val outcome =
            try {
                val stream = connectionProvider().openStream("shell:${wrapCommand(cmd)}")
                runStream(stream, timeoutMs)
            } catch (failure: InterruptedException) {
                Thread.currentThread().interrupt()
                ShellResult(-1, "wireless shell interrupted")
            } catch (failure: IOException) {
                DiagLog.log(TAG, "exchange failed: ${failure.javaClass.simpleName}")
                ShellResult(-1, "wireless shell unavailable")
            }
        return outcome
    }

    private fun runStream(
        stream: AdbConnection.AdbStream,
        timeoutMs: Long,
    ): ShellResult =
        try {
            val raw = stream.readAll(timeoutMs, MAX_OUTPUT_BYTES + MARKER_SLACK_BYTES)
            // Parse before truncating: at the size limit the marker is the only copy of the exit code.
            val (code, output) = parseExitMarker(raw.decodeToString())
            // A timeout with no marker means the exit code is unknown, which parseExitMarker already reports as -1.
            ShellResult(code, output.truncateBytes(MAX_OUTPUT_BYTES))
        } finally {
            stream.close()
        }

    companion object {
        private const val TAG = "selfadb"
        private const val MAX_COMMAND_BYTES = 2048
        private const val MAX_OUTPUT_BYTES = 64 * 1024
        private const val MARKER_SLACK_BYTES = 1024

        const val EXIT_MARKER = "__CLAVENT_EXIT__"

        fun wrapCommand(cmd: String): String = "$cmd; echo $EXIT_MARKER\$?"

        /** Splits the trailing exit-marker line off [output]; without a marker the code is -1 and output unchanged. */
        fun parseExitMarker(output: String): Pair<Int, String> {
            val markerIndex = output.lastIndexOf(EXIT_MARKER)
            var result = -1 to output
            if (markerIndex >= 0) {
                val tail = output.substring(markerIndex + EXIT_MARKER.length)
                val code = tail.trim().lineSequence().firstOrNull()?.toIntOrNull()
                if (code != null) {
                    result = code to output.substring(0, markerIndex)
                }
            }
            return result
        }
    }
}

private const val UTF8_CONTINUATION_MASK = 0xc0
private const val UTF8_CONTINUATION_PREFIX = 0x80

private fun String.truncateBytes(maxBytes: Int): String {
    val bytes = toByteArray(Charsets.UTF_8)
    if (bytes.size <= maxBytes) return this
    var end = maxBytes
    while (end > 0 && (bytes[end].toInt() and UTF8_CONTINUATION_MASK) == UTF8_CONTINUATION_PREFIX) end--
    return bytes.copyOfRange(0, end).decodeToString()
}
