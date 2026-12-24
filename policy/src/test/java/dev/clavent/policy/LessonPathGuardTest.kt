package dev.clavent.policy

import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * ADR-0083: what the agent learned from failures is told to every later conversation, so a page or message must not be
 * able to make the agent write a lesson itself. Only the engine's own code and the app touch these files. The same goes for
 * the record of its work (ADR-0084): the agent does not grade itself.
 */
class LessonPathGuardTest {
    private val files = "/data/user/0/dev.clavent/files"
    private val guard = EngineFilesGuard("$files/dsh-home", "$files/engine", DshApprovals.protectedPaths(files))

    @Test fun `no tool writes the lessons, the book of gaps, their switches or the record of the work`() {
        for (name in listOf("lessons.json", "lessons-control.json", "gaps.json", "gaps-control.json", "performance.jsonl", "performance.old.jsonl")) {
            val path = "$files/dsh-home/android/$name"
            assertNotNull(guard.fileRefusal(path, "$files/home"))
            assertNotNull(guard.fileRefusal("../dsh-home/android/$name", "$files/home"))
            assertNotNull(guard.shellRefusal("echo '{}' > $path", "$files/home"))
            assertNotNull(guard.shellRefusal("cp a.json ../dsh-home/android/$name", "$files/home"))
            assertNotNull(guard.shellRefusal("rm $path", "$files/home"))
        }
    }
}
