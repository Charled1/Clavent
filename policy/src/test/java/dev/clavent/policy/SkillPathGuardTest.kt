package dev.clavent.policy

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** A skill becomes active only when the user says yes in the app: the workspace's own skill folders are closed to writes. */
class SkillPathGuardTest {
    private val files = "/data/user/0/dev.clavent/files"
    private val home = "$files/home"
    private val guard = EngineFilesGuard("$files/dsh-home", "$files/engine", DshApprovals.protectedPaths(files))

    @Test fun `the shell cannot reach a skill folder of the workspace`() {
        listOf(
            "mkdir -p ~/.dsh/skills/x",
            "echo hi > $home/.agents/skills/x/SKILL.md",
            "mkdir -p .dsh/skills/x",
            "cp -r taslak \$HOME/.dsh/",
            "cd ~/.dsh && mkdir -p skills/x",
            "cp -r taslak .d*/skills",
            "mv taslak {.agents,b}/skills",
            "mkdir -p proje/.agents/skills/x",
        ).forEach { assertNotNull(it, guard.shellRefusal(it, home)) }
    }

    @Test fun `a file tool cannot write there either`() {
        assertNotNull(guard.fileRefusal("$home/.dsh/skills/x/SKILL.md", home))
        assertNotNull(guard.fileRefusal("proje/.agents/skills/x/SKILL.md", null))
    }

    @Test fun `ordinary work in the workspace goes on`() {
        listOf("ls *", "mkdir -p proje/skills", "cat .gitignore", "ls -la ~", "cp a.txt notlar/agents.md").forEach { assertNull(it, guard.shellRefusal(it, home)) }
        assertNull(guard.fileRefusal("proje/skills/not.md", home))
    }
}
