package dev.clavent.shizuku

/**
 * One door for shell-user (uid 2000) commands (ADR-0063): the Shizuku user service implements it today, and
 * the self-ADB wireless link is the fallback implementation behind the same interface. Callers still go
 * through Hardline/PolicyEngine/audit first; an implementation never widens that gate.
 */
interface PrivilegedShell {
    suspend fun exec(
        cmd: String,
        timeoutMs: Long = 30_000,
    ): ShellResult
}
