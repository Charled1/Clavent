package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ProcessTreeTest {
    private fun proc(
        root: File,
        pid: Long,
        parent: Long,
        uid: String = "1000",
    ) {
        val dir = File(root, pid.toString()).apply { mkdirs() }
        File(dir, "status").writeText("Name:\ttest\nUid:\t$uid\t$uid\t$uid\t$uid\nPPid:\t$parent\n")
    }

    @Test fun strictMapKeepsRootsAndSkipsVanishedOrOtherUidProcesses() {
        val root = Files.createTempDirectory("proc-tree").toFile()
        try {
            proc(root, 1, 0)
            proc(root, 2, 1)
            proc(root, 3, 1, "2000")
            File(root, "vanished").mkdirs() // no status file: ENOENT, already exited

            val map = processMapStrict(root, myUid = "1000").getOrThrow()
            assertEquals(mapOf(1L to 0L, 2L to 1L), map)
            assertEquals(listOf(2L), descendantsOfStrict(1L, root, myUid = "1000").getOrThrow())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun listingFailureIsNotAnEmptyTree() {
        val missing = File(Files.createTempDirectory("proc-missing").toFile(), "nope")
        assertTrue(processMapStrict(missing, myUid = "1000").isFailure)
    }

    @Test fun unreadableStatusIsFailureButMissingStatusIsSkipped() {
        val root = Files.createTempDirectory("proc-unreadable").toFile()
        try {
            val bad = File(root, "9").apply { mkdirs() }
            File(bad, "status").mkdirs() // readText() fails with "Is a directory", not ENOENT
            assertTrue(processMapStrict(root, myUid = "1000").isFailure)
            File(bad, "status").deleteRecursively()
            assertTrue(processMapStrict(root, myUid = "1000").getOrThrow().isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }
}
