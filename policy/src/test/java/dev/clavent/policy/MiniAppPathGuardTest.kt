package dev.clavent.policy

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Defense in depth (ADR-0061): installed mini apps change only through the miniapp_* tools. */
class MiniAppPathGuardTest {
    private val files = "/data/user/0/dev.clavent/files"
    private val guard =
        EngineFilesGuard(
            "$files/dsh-home",
            "$files/engine",
            DshApprovals.protectedPaths(files),
        )

    @Test fun `protectedPaths covers the apps directory`() {
        assertTrue(DshApprovals.protectedPaths(files).contains("$files/apps"))
    }

    @Test fun `engine reads of the apps directory are refused`() {
        assertNotNull(guard.readRefusal("$files/apps", "$files/home", search = false))
        assertNotNull(guard.readRefusal("$files/apps/fatura/index.html", "$files/home", search = false))
        assertNotNull(guard.readRefusal("$files/apps/fatura/kv.json", "$files/home", search = true))
    }

    @Test fun `engine writes and shell commands on the apps directory are refused`() {
        assertNotNull(guard.fileRefusal("$files/apps/fatura/index.html", "$files/home"))
        assertNotNull(guard.shellRefusal("rm -rf $files/apps/fatura", "$files/home"))
        assertNotNull(guard.shellRefusal("cat $files/apps/fatura/log.txt", "$files/home"))
    }

    /** t16 device report: the agent must be able to write mini-app source under its workspace apps folder. */
    @Test fun `the workspace apps folder stays open to the agent`() {
        val src = "$files/home/workspace/apps/t16-sayac"
        assertNull(guard.fileRefusal("$src/index.html", "$files/home"))
        assertNull(guard.fileRefusal("workspace/apps/t16-sayac/index.html", "$files/home"))
        assertNull(guard.fileRefusal("workspace/apps/t16-sayac/index.html", null))
        assertNull(guard.readRefusal("workspace/apps/t16-sayac", null, search = true))
        assertNull(guard.shellRefusal("mkdir -p workspace/apps/t16-sayac", "$files/home"))
        assertNull(guard.shellRefusal("mkdir -p $src", "$files/home"))
    }

    @Test fun `generic protected folder names elsewhere in the workspace are not secrets`() {
        assertNull(guard.fileRefusal("notes/connectors/a.md", "$files/home"))
        assertNull(guard.fileRefusal("logs/traces/a.txt", "$files/home"))
    }

    @Test fun `distinctive secret names are still refused anywhere`() {
        assertNotNull(guard.fileRefusal("copy/shared_prefs/x.xml", "$files/home"))
        assertNotNull(guard.readRefusal("backup/.claude.json", "$files/home", search = false))
        assertNotNull(guard.shellRefusal("cat old/phone_mcp.xml", "$files/home"))
    }
}
