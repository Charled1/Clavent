package dev.clavent.selfadb

import dev.clavent.diag.DiagLog
import dev.clavent.shizuku.ShellResult
import kotlinx.coroutines.CancellationException
import java.io.IOException

/**
 * The one-time `WRITE_SECURE_SETTINGS` grant (ADR-0063 item 7), as a fixed internal command.
 *
 * This single command is exempt from `Hardline.blockedShell`, by design and only here:
 * 1. No model, tool, prompt, or any other caller input can influence the string. It is built solely from
 *    the constants in this file plus the app's own [android.content.Context.getPackageName], validated
 *    against a strict package-name pattern before use, so it cannot carry spaces, separators, or a
 *    second command.
 * 2. It runs only from the explicit user tap on the setup grant button (`SelfAdbLink.grantWriteSecureSettings`
 *    called from the setup screen). The tap is the user's consent, in place of an approval dialog;
 *    it never runs right after pairing, never from a tool, and never in the background.
 * 3. Its only effect is granting our own app the one ADR-0063 permission. `pm grant` to our own package
 *    cannot touch any other app or setting.
 * 4. Every attempt is written to the app's shared audit log and the result is surfaced in
 *    `SelfAdbLink.grantState` and the setup UI.
 *
 * The model path gets no exemption: `ShellTool` still runs `Hardline.blockedShell` first, and Hardline
 * still refuses any model-supplied command that mentions our own package. No tool reaches this function.
 */
internal object WriteSecureSettingsGrant {
    const val PERMISSION = "android.permission.WRITE_SECURE_SETTINGS"

    internal const val MAX_ATTEMPTS = 2

    private val PACKAGE_NAME = Regex("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$")

    /** The exact grant command for [packageName] (ours, from the context); rejects anything else. */
    fun commandFor(packageName: String): String {
        require(PACKAGE_NAME.matches(packageName)) { "not an application package name" }
        return "pm grant $packageName $PERMISSION"
    }

    /**
     * Runs the grant at most [MAX_ATTEMPTS] times. Each attempt first verifies a connect link exists
     * ([ensureLink]); only then is [execOnce] run. Returns the last exit code, or -1 when no attempt
     * produced one (link or exec failure). Success is exit code 0 and stops the retry.
     */
    suspend fun attemptGrant(
        ensureLink: suspend () -> Unit,
        execOnce: suspend () -> ShellResult,
    ): Int {
        var lastCode = -1
        var attempts = 0
        while (attempts < MAX_ATTEMPTS) {
            attempts++
            val linked =
                try {
                    ensureLink()
                    true
                } catch (failure: CancellationException) {
                    throw failure
                } catch (failure: IOException) {
                    DiagLog.log(TAG, "grant connect link unavailable: ${failure.javaClass.simpleName}")
                    false
                }
            if (linked) {
                lastCode =
                    try {
                        execOnce().code
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (failure: IOException) {
                        DiagLog.log(TAG, "grant exec failed: ${failure.javaClass.simpleName}")
                        -1
                    }
                if (lastCode == 0) return 0
            }
        }
        return lastCode
    }

    private const val TAG = "selfadb"
}
