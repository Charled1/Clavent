package dev.clavent.policy

import dev.clavent.engine.ApprovalRequest
import dev.clavent.ui.ApprovalLook
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths

/** Task 7: every dsh engine approval goes through hardline, task allow-lists, the approval center and audit. */
class DshApprovalsTest {
    private val files = "/data/user/0/dev.clavent/files"

    @Before fun setOwnPackage() {
        Hardline.ownPackage = "dev.clavent"
    }

    /** Records every ask; answers like full-approval mode would (always yes) unless told otherwise. */
    private class RecordingApprovals(var answer: Boolean = true) : Approvals {
        val asked = mutableListOf<Triple<String, String, String>>()
        var hang: CompletableDeferred<Boolean>? = null

        override suspend fun request(
            tool: String,
            title: String,
            detail: String,
        ): Boolean {
            asked += Triple(tool, title, detail)
            hang?.let { return it.await() }
            return answer
        }
    }

    private val auditLines = mutableListOf<String>()

    private fun dsh(
        approvals: Approvals,
        allow: Map<String, Set<String>> = emptyMap(),
        timeoutMs: Long = 5_000L,
    ) = DshApprovals(
        approvals = approvals,
        audit = { auditLines += it },
        taskAllow = { allow[it] },
        strings = { res, arg -> "title:$res:${arg ?: ""}" },
        dshHome = "$files/dsh-home",
        engineRoot = "$files/engine",
        timeoutMs = timeoutMs,
    )

    private fun req(
        tool: String,
        vararg input: Pair<String, String>,
        session: String = "chat-1",
    ) = ApprovalRequest(session, tool, null, JsonObject(input.associate { it.first to JsonPrimitive(it.second) }))

    private fun decide(
        d: DshApprovals,
        r: ApprovalRequest,
    ) = runBlocking { d.decide(r) }

    @Test fun hardlineShellDeniedEvenInFullMode() {
        val approvals = RecordingApprovals(answer = true)
        val d = dsh(approvals)
        assertFalse(decide(d, req("bash", "command" to "reboot")))
        assertFalse(decide(d, req("shell", "command" to "settings put secure enabled_accessibility_services x")))
        assertFalse(decide(d, req("pwsh", "command" to "reboot")))
        assertFalse(decide(d, req("terminal_send", "text" to "reboot")))
        assertTrue("hardline must be checked before asking", approvals.asked.isEmpty())
    }

    @Test fun engineShellMayUseExitCodesAndVariablesButStillHitsTheFloor() {
        val approvals = RecordingApprovals(answer = true)
        val d = dsh(approvals)
        // Report 2026-12-05: $? and exit codes are ordinary diagnostics in the engine shell (app sandbox).
        assertTrue(decide(d, req("bash", "command" to "false; echo after-false=\$?")))
        assertTrue(decide(d, req("bash", "command" to "ls; exit 7")))
        assertTrue(decide(d, req("bash", "command" to "echo \$HOME")))
        assertFalse("words are still checked", decide(d, req("bash", "command" to "echo \$HOME; reboot")))
        // The Shizuku-backed adb shell keeps the strict rule.
        assertFalse(decide(d, req("adb_shell", "command" to "echo \$X")))
    }

    @Test fun hardlineRefusalSaysWhichRuleAndThatOnlyThisCallWasRefused() {
        val d = dsh(RecordingApprovals(answer = true))
        val answer = runBlocking { d.answer(req("bash", "command" to "reboot")) }
        assertEquals(Refusal.HARDLINE, answer.refusal)
        assertTrue(answer.detail.orEmpty(), answer.detail.orEmpty().contains("reboot"))
    }

    @Test fun hardlineAppliesToTaskSessionsToo() {
        val approvals = RecordingApprovals()
        val d = dsh(approvals, allow = mapOf("auto_7_abc" to setOf("bash")))
        assertFalse(decide(d, req("bash", "command" to "reboot", session = "auto_7_abc")))
    }

    @Test fun engineSelfModificationDeniedEvenInFullMode() {
        val approvals = RecordingApprovals(answer = true)
        val d = dsh(approvals, allow = mapOf("auto_1_x" to setOf("bash", "write", "edit")))
        // file writers
        assertFalse(decide(d, req("write", "path" to "$files/dsh-home/android/app-layer.patch.yml", "content" to "x")))
        assertFalse(decide(d, req("edit", "path" to "$files/dsh-home/config.yml")))
        assertFalse(decide(d, req("write", "path" to "$files/dsh-home/sub/cordis.patch.yml")))
        assertFalse(decide(d, req("write", "path" to "$files/engine/abcdef0123456789/main.mjs")))
        assertFalse(decide(d, req("str_replace_editor", "path" to "$files/engine/x.js")))
        assertFalse(decide(d, req("write", "path" to "$files/home/../dsh-home/android/app-layer.patch.yml")))
        assertFalse(decide(d, req("write", "path" to "../dsh-home/x.yml", "cwd" to "$files/home")))
        assertFalse(decide(d, req("write", "path" to "dsh-home/x.yml")))
        assertFalse(decide(d, req("apply_patch", "input" to "*** Update File: $files/dsh-home/android/app-layer.patch.yml")))
        // shell
        assertFalse(decide(d, req("bash", "command" to "echo x > $files/dsh-home/android/app-layer.patch.yml")))
        assertFalse(decide(d, req("bash", "command" to "cp a ../dsh-home/android/app-layer.patch.yml")))
        assertFalse(decide(d, req("bash", "command" to "rm -r ../engine/abc")))
        assertFalse(decide(d, req("bash", "command" to "echo x > app-layer.patch.yml", "cwd" to "$files/dsh-home/android")))
        // task sessions are not an escape hatch
        assertFalse(decide(d, req("write", "path" to "$files/engine/a.js", session = "auto_1_x")))
        assertTrue("protected paths must be denied before asking", approvals.asked.isEmpty())
    }

    @Test fun engineGuardCatchesGlobsAliasesAndSubstitution() {
        val approvals = RecordingApprovals(answer = true)
        val d = dsh(approvals)
        assertFalse(decide(d, req("bash", "command" to "cat ../dsh-h*/android/x.yml")))
        assertFalse(decide(d, req("bash", "command" to "cp x ../{dsh-home,y}/a.yml")))
        assertFalse(decide(d, req("bash", "command" to "cd .. && rm -rf en?ine")))
        assertFalse(decide(d, req("bash", "command" to "cat `echo x`")))
        assertFalse(decide(d, req("bash", "command" to "ls", "cwd" to "/data/data/dev.clavent/files/engine/abc")))
        assertFalse(decide(d, req("write", "path" to "/data/data/dev.clavent/files/dsh-home/a.json")))
        assertTrue(approvals.asked.isEmpty())
        assertTrue(decide(d, req("bash", "command" to "[ -f a.txt ] && cat a.txt")))
    }

    @Test fun recursiveCommandsWalkingUpAreDenied() {
        val approvals = RecordingApprovals(answer = true)
        val d = dsh(approvals)
        val home = "$files/home"
        assertFalse(decide(d, req("bash", "command" to "find .. -name \"*.patch.yml\" -delete", "cwd" to home)))
        assertFalse(decide(d, req("bash", "command" to "find / -name x.yml -delete", "cwd" to home)))
        assertFalse(decide(d, req("bash", "command" to "find .. -name x -exec rm {} +", "cwd" to home)))
        assertFalse(decide(d, req("bash", "command" to "cd .. && rm -rf engine", "cwd" to home)))
        assertFalse(decide(d, req("bash", "command" to "chmod -R 000 ../*", "cwd" to home)))
        assertFalse(decide(d, req("bash", "command" to "ln -s .. up", "cwd" to home)))
        assertFalse(decide(d, req("bash", "command" to "ln -s / up", "cwd" to home)))
        assertFalse("unknown cwd + walking up + destructive", decide(d, req("bash", "command" to "find .. -delete")))
        assertTrue(approvals.asked.isEmpty())
    }

    @Test fun harmlessCommandsWithResolvableCwdStillAsk() {
        val approvals = RecordingApprovals(answer = true)
        val d = dsh(approvals)
        val home = "$files/home"
        assertTrue(decide(d, req("bash", "command" to "find / -name x.txt", "cwd" to home)))
        assertTrue(decide(d, req("bash", "command" to "ls *", "cwd" to home)))
        assertTrue(decide(d, req("bash", "command" to "git commit -m \"fix engine\"", "cwd" to home)))
        assertTrue(decide(d, req("bash", "command" to "rm -rf build", "cwd" to home)))
        assertEquals(4, approvals.asked.size)
    }

    @Test fun symlinkIntoEngineFilesIsResolved() {
        val tmp = Files.createTempDirectory("dshguard").toFile()
        try {
            val filesDir = File(tmp, "files")
            val home = File(filesDir, "home").apply { mkdirs() }
            File(filesDir, "engine/abc").mkdirs()
            File(filesDir, "dsh-home/android").mkdirs()
            val linked =
                try {
                    Files.createSymbolicLink(File(home, "up").toPath(), Paths.get(".."))
                    true
                } catch (e: Exception) {
                    // Windows without symlink privilege: a directory junction needs none and is followed the same way.
                    System.getProperty("os.name").startsWith("Windows") &&
                        ProcessBuilder("cmd", "/c", "mklink", "/J", File(home, "up").path, filesDir.path)
                            .redirectErrorStream(true).start().waitFor() == 0
                }
            org.junit.Assume.assumeTrue("host file system cannot create symlinks", linked)
            val approvals = RecordingApprovals(answer = true)
            val d =
                DshApprovals(
                    approvals = approvals,
                    audit = { auditLines += it },
                    taskAllow = { null },
                    strings = { _, _ -> "t" },
                    dshHome = File(filesDir, "dsh-home").path,
                    engineRoot = File(filesDir, "engine").path,
                )
            assertFalse(decide(d, req("write", "path" to "up/engine/abc/main.mjs", "cwd" to home.path)))
            assertFalse(decide(d, req("write", "path" to File(home, "up/dsh-home/android/new.yml").path)))
            assertTrue(approvals.asked.isEmpty())
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test fun toolNamesAreCaseInsensitiveAndShellAliasesCovered() {
        val approvals = RecordingApprovals(answer = true)
        val d = dsh(approvals)
        assertFalse(decide(d, req("BASH", "command" to "reboot")))
        assertFalse(decide(d, req("adb_shell", "command" to "reboot")))
        assertFalse(decide(d, req("termux_run", "command" to "reboot")))
        assertTrue(approvals.asked.isEmpty())
    }

    @Test fun shellWithoutCommandIsDenied() {
        val approvals = RecordingApprovals(answer = true)
        val d = dsh(approvals)
        assertFalse(decide(d, req("bash", "command" to "   ")))
        assertFalse(decide(d, req("bash", "cwd" to "$files/home")))
        assertTrue(approvals.asked.isEmpty())
        assertEquals(2, auditLines.count { it.contains("DENY") })
    }

    @Test fun internalErrorFailsClosedAndIsAudited() {
        val approvals = RecordingApprovals(answer = true)
        val d =
            DshApprovals(
                approvals = approvals,
                audit = { auditLines += it },
                taskAllow = { error("boom") },
                strings = { _, _ -> error("boom") },
                dshHome = "$files/dsh-home",
                engineRoot = "$files/engine",
            )
        assertFalse(decide(d, req("bash", "command" to "ls", session = "auto_1_a")))
        assertFalse(decide(d, req("bash", "command" to "ls")))
        assertEquals(2, auditLines.count { it.contains("DENY") })
    }

    @Test fun ordinaryFilesAndCommandsStillReachApprovals() {
        val approvals = RecordingApprovals(answer = true)
        val d = dsh(approvals)
        assertTrue(decide(d, req("write", "path" to "$files/home/work/notes.yml", "content" to "a: 1")))
        assertTrue(decide(d, req("bash", "command" to "ls -la", "cwd" to "$files/home")))
        assertEquals(2, approvals.asked.size)
    }

    @Test fun taskSessionUsesAllowListOnly() {
        val d = dsh(RecordingApprovals(answer = true), allow = mapOf("auto_42_u" to setOf("bash")))
        assertTrue(decide(d, req("bash", "command" to "ls", session = "auto_42_u")))
        assertFalse(decide(d, req("write", "path" to "/sdcard/a.txt", session = "auto_42_u")))
        assertFalse("unknown task has no allow-list", decide(d, req("bash", "command" to "ls", session = "auto_99_z")))
    }

    @Test fun taskSessionNeverPromptsUser() {
        val approvals = RecordingApprovals(answer = true)
        val d = dsh(approvals, allow = mapOf("auto_42_u" to setOf("bash")))
        decide(d, req("bash", "command" to "ls", session = "auto_42_u"))
        decide(d, req("write", "path" to "/sdcard/a.txt", session = "auto_42_u"))
        assertTrue(approvals.asked.isEmpty())
    }

    @Test fun normalCallGoesToApprovals() {
        val approvals = RecordingApprovals(answer = true)
        val d = dsh(approvals)
        assertTrue(decide(d, req("bash", "command" to "ls -la")))
        val big = "x".repeat(5_000)
        approvals.answer = false
        assertFalse(decide(d, req("write", "path" to "/sdcard/a.txt", "content" to big)))
        assertEquals("dsh_bash", approvals.asked[0].first)
        assertEquals("ls -la", approvals.asked[0].third)
        assertEquals("dsh_write", approvals.asked[1].first)
        assertEquals("/sdcard/a.txt", approvals.asked[1].third)
        assertTrue(approvals.asked[1].second.startsWith("title:"))
    }

    @Test fun approvalDetailIsTruncatedAndNeverCarriesFileContent() {
        val approvals = RecordingApprovals()
        val d = dsh(approvals)
        decide(d, req("bash", "command" to "echo " + "y".repeat(2_000)))
        decide(d, req("some_mcp_tool", "blob" to "z".repeat(2_000)))
        decide(d, req("edit", "path" to "/sdcard/a.txt", "old_string" to "SECRET_OLD", "new_string" to "SECRET_NEW"))
        approvals.asked.forEach { assertTrue("detail too long: ${it.third.length}", it.third.length <= DshApprovals.MAX_DETAIL) }
        assertFalse(approvals.asked[2].third.contains("SECRET"))
    }

    @Test fun approvalTimeoutAnswersRejected() {
        val approvals = RecordingApprovals().apply { hang = CompletableDeferred() }
        val d = dsh(approvals, timeoutMs = 50L)
        assertFalse(decide(d, req("bash", "command" to "ls")))
        assertTrue(auditLines.last().contains("DENY"))
    }

    @Test fun `a chat's question outlives the limit and takes the late yes`() =
        runBlocking {
            val late = CompletableDeferred<Boolean>()
            val d = dsh(RecordingApprovals().apply { hang = late }, timeoutMs = 50L)
            val answer = async(TaskCalls.Patient()) { d.decide(req("bash", "command" to "ls")) }
            delay(300)
            assertTrue(answer.isActive)
            late.complete(true)
            assertTrue(answer.await())
        }

    @Test fun `what holds the screen or a price keeps its minute`() {
        listOf("screen_tap", "screen_type", "app_open", "futures_order", "phone_unlock").forEach { assertFalse(it, ApprovalLook.keeps(it)) }
        listOf("bash", "sms_send", "notif_reply", "file_write", "calendar_add", "web_fetch").forEach { assertTrue(it, ApprovalLook.keeps(it)) }
    }

    @Test fun approvalErrorAnswersRejected() {
        val failing =
            object : Approvals {
                override suspend fun request(
                    tool: String,
                    title: String,
                    detail: String,
                ): Boolean = error("boom")
            }
        assertFalse(decide(dsh(failing), req("bash", "command" to "ls")))
    }

    @Test fun auditGetsEveryDecision() {
        val approvals = RecordingApprovals(answer = true)
        val d = dsh(approvals, allow = mapOf("auto_1_a" to setOf("bash")))
        decide(d, req("bash", "command" to "reboot"))
        decide(d, req("write", "path" to "$files/engine/x.js"))
        decide(d, req("bash", "command" to "ls", session = "auto_1_a"))
        decide(d, req("write", "path" to "/sdcard/a", session = "auto_1_a"))
        decide(d, req("bash", "command" to "echo hi"))
        assertEquals(5, auditLines.size)
        assertTrue(auditLines[0].contains("bash") && auditLines[0].contains("DENY") && auditLines[0].contains("reboot"))
        assertTrue(auditLines[1].contains("write") && auditLines[1].contains("DENY"))
        assertTrue(auditLines[2].contains("ALLOW"))
        assertTrue(auditLines[3].contains("DENY"))
        assertTrue(auditLines[4].contains("ALLOW") && auditLines[4].contains("echo hi"))
    }

    @Test fun cancelledWhileAskingIsAuditedAsDenyAndPropagates() =
        runBlocking {
            val approvals = RecordingApprovals().apply { hang = CompletableDeferred() }
            val d = dsh(approvals)
            var outcome: Throwable? = null
            val job =
                launch {
                    try {
                        d.decide(req("bash", "command" to "ls"))
                    } catch (e: CancellationException) {
                        outcome = e
                        throw e
                    }
                }
            while (approvals.asked.isEmpty()) yield()
            job.cancel() // the engine channel closed while the card was up
            job.join()
            assertTrue("cancellation is not turned into an answer", outcome is CancellationException)
            assertTrue(auditLines.last(), auditLines.last().contains("DENY via=cancelled"))
        }

    @Test fun taskReadsMustAlsoBeOnTheAllowList() {
        val approvals = RecordingApprovals(answer = true)
        val audit = mutableListOf<String>()
        val d = DshApprovals.forTask(setOf("read"), { audit += it }, "$files/dsh-home", "$files/engine")
        assertTrue(decide(d, req("read", "file_path" to "$files/home/notes.md", session = "auto_t_read")))
        assertFalse(decide(d, req("grep", "pattern" to "Bearer", "path" to "$files/home", session = "auto_t_read")))
        assertTrue(approvals.asked.isEmpty())
        assertTrue(audit.any { it.contains("tool=read ALLOW via=task allow-list") })
        assertTrue(audit.any { it.contains("tool=grep DENY via=task allow-list") })
    }

    @Test fun chatEngineStdinApprovalIsNotMarkedPhoneMcp() =
        runBlocking {
            val approvals =
                object : Approvals {
                    override suspend fun request(
                        tool: String,
                        title: String,
                        detail: String,
                    ): Boolean {
                        assertTrue(currentCoroutineContext()[TaskCalls.PhoneMcp] == null)
                        return true
                    }
                }
            assertTrue(dsh(approvals).decide(req("bash", "command" to "ls")))
        }

    // ── Task 11 fix round 1: phone-mcp tokens sit in same-uid files; no engine tool may read or write them ──

    private val data = "/data/user/0/dev.clavent"

    @Test fun shellReadsOfTokenHoldersAreRefusedEvenInFullMode() {
        val approvals = RecordingApprovals(answer = true) // full mode: would allow anything it is asked
        val d = dsh(approvals)
        val refused =
            listOf(
                "cat /proc/self/environ",
                "cat /proc/1234/environ",
                "tr -d x < /proc/4321/environ",
                "cd /proc/1234 && cat environ",
                "cat /proc/*/cmdline",
                "head -c 100 /proc/self/mem",
                "cat $data/shared_prefs/phone_mcp.xml",
                "cat /data/data/dev.clavent/shared_prefs/approvals.xml",
                "cat ../shared_prefs/phone_mcp.xml",
                "cat $files/rootfs/root/.claude.json",
                "grep -r Bearer $data",
                "cd $data && grep -r Bearer .",
                "rg Bearer /",
                "cp -r $data/sha* /sdcard/",
            )
        for (c in refused) assertFalse(c, decide(d, req("bash", "command" to c, "cwd" to "$files/home")))
        assertTrue("nothing reached the approval center: ${approvals.asked}", approvals.asked.isEmpty())
        assertTrue(auditLines.all { it.contains("DENY via=hardline") })
        // Ordinary commands still go to the approval center.
        assertTrue(auditLines.toString(), decide(d, req("bash", "command" to "echo environment; ls notes", "cwd" to "$files/home")))
        assertEquals(1, approvals.asked.size)
    }

    @Test fun fileToolsOnTokenHoldersAreRefusedEvenInFullMode() {
        val approvals = RecordingApprovals(answer = true)
        val d = dsh(approvals)
        assertFalse(decide(d, req("read", "file_path" to "/proc/self/environ")))
        assertFalse(decide(d, req("read", "file_path" to "/proc/77/environ")))
        assertFalse(decide(d, req("read", "file_path" to "$data/shared_prefs/phone_mcp.xml")))
        assertFalse(decide(d, req("read", "file_path" to "../shared_prefs/phone_mcp.xml", "cwd" to "$files/home")))
        assertFalse(decide(d, req("grep", "pattern" to "Bearer", "path" to data)))
        assertFalse(decide(d, req("glob", "pattern" to "**/shared_prefs/*", "path" to "$files")))
        assertFalse(decide(d, req("write", "file_path" to "$data/shared_prefs/phone_mcp.xml")))
        assertFalse(decide(d, req("edit", "file_path" to "$files/rootfs/root/.claude.json")))
        assertTrue(approvals.asked.isEmpty())
        // A plain read is allowed without a card; a write elsewhere still asks.
        assertTrue(decide(d, req("read", "file_path" to "$files/home/notes.md")))
        assertTrue(approvals.asked.isEmpty())
        assertTrue(decide(d, req("write", "file_path" to "$files/home/notes.md")))
        assertEquals(1, approvals.asked.size)
    }

    @Test fun taskPeerCannotReadTokenHoldersEvenWithBashListed() {
        val auditTask = mutableListOf<String>()
        val d = DshApprovals.forTask(setOf("bash", "read"), { auditTask += it }, "$files/dsh-home", "$files/engine")
        assertFalse(decide(d, req("bash", "command" to "cat /proc/1234/environ", session = "auto_t_1")))
        assertFalse(decide(d, req("bash", "command" to "cat $data/shared_prefs/phone_mcp.xml", session = "auto_t_1")))
        assertFalse(decide(d, req("read", "file_path" to "/proc/self/environ", session = "auto_t_1")))
        assertTrue(decide(d, req("bash", "command" to "ls", "cwd" to "$files/home", session = "auto_t_1")))
        assertEquals(4, auditTask.size)
    }

    /** F1/F3: secret env reads, env dumps and variable indirection are refused before any card, even in full mode. */
    @Test fun secretEnvReadsAndVariableIndirectionAreRefusedEvenInFullMode() {
        val approvals = RecordingApprovals(answer = true) // full mode: would allow anything it is asked
        val d = dsh(approvals)
        val refused =
            listOf(
                "echo \$DSH_ANDROID_KEY_OPENAI",
                "echo \${DSH_MCP_PHONE_AUTHORIZATION}",
                "printenv",
                "env",
                "jq -n env",
                "node -e 'console.log(process.env)'",
                "node -e 'console.log(process.env.DSH_ANDROID_KEY_OPENAI)'",
                "A=rm; \$A -rf /sdcard/DCIM",
                "X=reboot; \$X",
                "A=rm; echo hi",
            )
        for (c in refused) assertFalse(c, decide(d, req("bash", "command" to c, "cwd" to "$files/home")))
        assertTrue("nothing reached the approval center: ${approvals.asked}", approvals.asked.isEmpty())
        // Ordinary variables still reach the approval center.
        assertTrue(decide(d, req("bash", "command" to "echo \$HOME", "cwd" to "$files/home")))
        assertEquals(1, approvals.asked.size)
    }
}
