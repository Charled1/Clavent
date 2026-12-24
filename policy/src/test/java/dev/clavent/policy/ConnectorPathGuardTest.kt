package dev.clavent.policy

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Defense in depth (ADR-0004): the engine's shell/file tools may not touch the connectors dir. */
class ConnectorPathGuardTest {
    private val files = "/data/user/0/dev.clavent/files"
    private val guard =
        EngineFilesGuard(
            "$files/dsh-home",
            "$files/engine",
            DshApprovals.protectedPaths(files),
        )

    @Test fun `protectedPaths covers the connectors directory`() {
        assertTrue(DshApprovals.protectedPaths(files).contains("$files/connectors"))
    }

    @Test fun `reads of the connectors directory are refused`() {
        assertNotNull(guard.readRefusal("$files/connectors", "$files/home", search = false))
        assertNotNull(guard.readRefusal("$files/connectors/fatura.yaml", "$files/home", search = false))
        assertNotNull(guard.readRefusal("$files/connectors", "$files/home", search = true))
    }

    @Test fun `the goals' record is closed to the engine's own tools`() {
        assertNotNull(guard.readRefusal("$files/goals/goals.sealed", "$files/home", search = false))
        assertNotNull(guard.fileRefusal("$files/goals/plan.json", "$files/home"))
        assertNotNull(guard.shellRefusal("cp x $files/goals/plan.json", "$files/home"))
    }

    @Test fun `writes and shell commands on the connectors directory are refused`() {
        assertNotNull(guard.fileRefusal("$files/connectors/new.yaml", "$files/home"))
        assertNotNull(guard.shellRefusal("cat $files/connectors/fatura.yaml", "$files/home"))
        assertNotNull(guard.shellRefusal("rm $files/connectors/fatura.yaml", "$files/home"))
    }
}
