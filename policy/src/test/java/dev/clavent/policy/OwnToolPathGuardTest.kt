package dev.clavent.policy

import org.junit.Assert.assertNotNull
import org.junit.Test

/** ADR-0109: the shelves hold the user's yes, so no file or shell tool may write, replace or remove one. */
class OwnToolPathGuardTest {
    private val files = "/data/user/0/dev.clavent/files"
    private val guard = EngineFilesGuard("$files/dsh-home", "$files/engine", DshApprovals.protectedPaths(files))

    @Test fun `the engine cannot approve its own tool by writing the file`() {
        for (path in listOf("$files/own-tools/toplam.json", "../own-tools/toplam.json", "$files/own-tools")) {
            assertNotNull(path, guard.fileRefusal(path, "$files/home"))
            assertNotNull(path, guard.shellRefusal("cp a.json $path", "$files/home"))
            assertNotNull(path, guard.shellRefusal("rm -r $path", "$files/home"))
        }
    }
}
