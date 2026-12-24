package dev.clavent.policy

import dev.clavent.engine.ApprovalRequest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * OpenCode audit P0.0: the threat model says engine tools may write app data only inside the workspace (`files/home`),
 * in every mode. That check (the old `PrivateDirs`) was lost in the a776b8a merge; only the engine's own files and the token
 * holders stayed guarded, so the audit log, `files/bin` on the engine's PATH and the Room databases were writable.
 * Invariant: shell, file and patch tools may touch the app data dir only under `files/home` and `cache/tmp` (TMPDIR).
 * Reads through the read tools keep their own (secret-path) rules.
 */
class PrivateDataGuardTest {
    private val data = "/data/user/0/dev.clavent"
    private val files = "$data/files"
    private val home = "$files/home"

    @Before fun setOwnPackage() {
        Hardline.ownPackage = "dev.clavent"
    }

    private class Yes : Approvals {
        var asked = 0

        override suspend fun request(
            tool: String,
            title: String,
            detail: String,
        ): Boolean {
            asked++
            return true
        }
    }

    private val audit = mutableListOf<String>()
    private val yes = Yes()
    private val chat =
        DshApprovals(
            approvals = yes,
            audit = { audit += it },
            taskAllow = { null },
            strings = { _, _ -> "t" },
            dshHome = "$files/dsh-home",
            engineRoot = "$files/engine",
        )
    private val task =
        DshApprovals.forTask(setOf("bash", "write", "edit", "apply_patch"), { audit += it }, "$files/dsh-home", "$files/engine")

    private fun req(
        tool: String,
        vararg input: Pair<String, String>,
        session: String = "chat-1",
    ) = ApprovalRequest(session, tool, null, JsonObject(input.associate { it.first to JsonPrimitive(it.second) }))

    private fun ok(
        tool: String,
        vararg input: Pair<String, String>,
    ) = runBlocking { chat.decide(req(tool, *input)) }

    @Test
    fun `writes outside the workspace are refused even in full mode`() {
        listOf(
            "$files/logs/audit.log",
            "$files/bin/ls",
            "$data/databases/budget.db",
            "$files/memory/x",
            "$files/usage.json",
            "$data/no_backup/x",
            "$data/cache/x",
            "/data/data/dev.clavent/files/logs/audit.log",
        ).forEach { assertFalse(it, ok("write", "path" to it, "content" to "x")) }
        assertFalse(ok("edit", "path" to "../logs/audit.log", "cwd" to home))
        assertFalse(ok("apply_patch", "input" to "*** Update File: $files/logs/audit.log"))
        assertTrue("refused before any card", yes.asked == 0)
        assertTrue(audit.all { it.contains("DENY") })
    }

    @Test
    fun `shell commands that reach app data outside the workspace are refused`() {
        listOf(
            "echo x >> $files/logs/audit.log",
            "echo x > ../logs/audit.log",
            "cd .. && echo x > logs/audit.log",
            "cp evil ../bin/rg",
            "sqlite3 $data/databases/budget.db 'delete from entry'",
            // Variables never get this far (hardline refuses `$`); kept as a regression net.
            "echo x > \$HOME/../logs/audit.log",
            "echo x > ~/../logs/audit.log",
            "cd ~/.. && rm logs/audit.log",
            "cd ~ && cd .. && rm usage.json",
        ).forEach { assertFalse(it, ok("bash", "command" to it, "cwd" to home)) }
        assertFalse(ok("bash", "command" to "ls", "cwd" to "$files/logs"))
        assertTrue(yes.asked == 0)
    }

    @Test
    fun `task runs get the same refusal`() {
        assertFalse(runBlocking { task.decide(req("write", "path" to "$files/logs/audit.log", session = "auto_1_x")) })
        assertFalse(runBlocking { task.decide(req("bash", "command" to "rm ../usage.json", "cwd" to home, session = "auto_1_x")) })
    }

    @Test
    fun `the workspace and TMPDIR stay open`() {
        assertTrue("abs", ok("write", "path" to "$home/notes.md", "content" to "x"))
        assertTrue("relative, no cwd", ok("write", "path" to "notes.md", "content" to "x"))
        assertTrue("tmp", ok("write", "path" to "$data/cache/tmp/a.txt", "content" to "x"))
        listOf(
            "mkdir -p out && echo x > out/a.txt",
            "echo x > ~/a.txt && cat out/a.txt",
            "cd ~ && ls -la /sdcard/Download",
            "ls *.md",
        ).forEach {
            val allowed = ok("bash", "command" to it, "cwd" to home)
            assertTrue("$it ${audit.lastOrNull()}", allowed)
        }
    }

    @Test
    fun `a symlink from the workspace into app data is followed`() {
        val tmp = java.nio.file.Files.createTempDirectory("privguard").toFile()
        try {
            val filesDir = java.io.File(tmp, "files")
            val ws = java.io.File(filesDir, "home").apply { mkdirs() }
            java.io.File(filesDir, "logs").mkdirs()
            val linked =
                try {
                    java.nio.file.Files.createSymbolicLink(java.io.File(ws, "up").toPath(), java.nio.file.Paths.get(".."))
                    true
                } catch (e: Exception) {
                    System.getProperty("os.name").startsWith("Windows") &&
                        ProcessBuilder("cmd", "/c", "mklink", "/J", java.io.File(ws, "up").path, filesDir.path)
                            .redirectErrorStream(true).start().waitFor() == 0
                }
            org.junit.Assume.assumeTrue("host file system cannot create symlinks", linked)
            val d =
                DshApprovals(
                    approvals = yes,
                    audit = { audit += it },
                    taskAllow = { null },
                    strings = { _, _ -> "t" },
                    dshHome = java.io.File(filesDir, "dsh-home").path,
                    engineRoot = java.io.File(filesDir, "engine").path,
                )
            assertFalse(runBlocking { d.decide(req("write", "path" to "up/logs/audit.log", "cwd" to ws.path)) })
            assertTrue(runBlocking { d.decide(req("write", "path" to "notes.md", "cwd" to ws.path)) })
        } finally {
            tmp.deleteRecursively()
        }
    }
}
