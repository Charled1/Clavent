package dev.clavent.tools.system

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.Verification
import dev.clavent.mcp.Verify
import dev.clavent.mcp.schema
import dev.clavent.mcp.untrusted
import dev.clavent.policy.Hardline
import dev.clavent.selfadb.PrivilegedShells
import dev.clavent.selfadb.ShellTransport
import dev.clavent.tools.screen.LiveDock
import dev.clavent.tools.screen.OwnTouches
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Android shell as the shell user (like `adb shell`) through the privileged-shell door (ADR-0063).
 * Every call is approved on the phone.
 */
class ShellTool(private val agent: ShellDisplayTarget? = null) : PhoneTool {
    override val name = "android_shell"
    override val description =
        """
        Run an Android shell command as the shell user (like `adb shell`) through Shizuku (or Clavent's own paired wireless-ADB fallback when Shizuku is not running): settings, cmd, am, pm list, dumpsys, input, svc, wm.
        This is the phone's Android side, not the Linux (proot) shell you already have; use it only for Android system things.
        Scripts and input loops work too (`sh /sdcard/x.sh`), for jobs too fast for screen_tap; give them a timeoutMs long enough and an end of their own.
        Policy: always asks on the phone; some commands (reboot, uninstall, wiping, lock settings) are never allowed.
        """.trimIndent()
    private val built =
        schema {
            string("command", "Shell command", required = true)
            integer("timeoutMs", "Default 20000, max 120000")
        }
    override val inputSchema: JsonObject = built.first
    override val risk = Risk.SENSITIVE
    override val needsUnlock = false
    override val group = "system"

    override fun summarize(args: JsonObject) = "Android shell:\n" + ((args["command"] as? JsonPrimitive)?.content ?: "?")

    override suspend fun execute(
        args: JsonObject,
        ctx: ToolContext,
    ): ToolResult {
        val a = Args(args, built.second)
        val command = onBackgroundScreen(a.reqStr("command"))
        Hardline.blockedShell(command)?.let { return ToolResult("Refused by hardline policy ($it).", Effect.FAILED) }
        // ADR-0063: Shizuku stays preferred; Clavent's own wireless-ADB link is only the fallback
        // when Shizuku is not ready.
        if (PrivilegedShells.current() == ShellTransport.NONE) {
            val message =
                "No privileged shell is available. Ask the user to open Shizuku, start it and " +
                    "allow Clavent, or pair Clavent's own wireless fallback in Setup."
            return ToolResult(message, Effect.NEEDS_USER)
        }
        // A script may touch the screen at any moment: the live strip is out of its way, and its touches are ours.
        val r =
            LiveDock.hidden {
                OwnTouches.shared.during { PrivilegedShells.exec(command, (a.int("timeoutMs") ?: 20_000).coerceIn(1_000, 120_000).toLong()) }
            }
        val effect = if (r.code == 0) Effect.CHANGED else Effect.FAILED
        val verification = if (r.code == 0) Verify.parseSettingsPut(command)?.let { readBack(it) } else null
        return ToolResult(
            "exit ${r.code}\n" + untrusted("android_shell", r.output.trimEnd().ifEmpty { "(no output)" }),
            effect,
            verification = verification,
        )
    }

    /** A plain `settings put` reads its value back (audit C.12); a failed or slow read is UNVERIFIED. */
    private suspend fun readBack(put: Verify.SettingsPut): Verification =
        try {
            val got = PrivilegedShells.exec("settings get ${put.namespace} ${put.key}", Verify.TIMEOUT_MS)
            if (got.code == 0) Verify.setting(put.value, got.output) else Verification.UNVERIFIED
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Verification.UNVERIFIED
        }

    /** `am start` opens on the background screen too instead of interrupting the user. */
    private suspend fun onBackgroundScreen(command: String): String {
        val m = AM_START.find(command) ?: return command
        if (agent == null || "--display" in command) return command
        val id = agent.ensure() ?: return command
        return command.replaceRange(m.range, m.value + " --display $id")
    }

    private companion object {
        val AM_START = Regex("^\\s*(?:cmd activity|am) start(?:-activity)?")
    }
}
