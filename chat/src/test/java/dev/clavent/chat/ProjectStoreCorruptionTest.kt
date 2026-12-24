package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

/** Report §4.8: a corrupt projects.json is preserved with a timestamp and restored from .bak when valid. */
class ProjectStoreCorruptionTest {
    @get:Rule val tmp = TemporaryFolder()

    private val fixedNow: () -> Instant = { Instant.parse("2026-12-12T12:00:00Z") }

    private fun store() = ProjectStore(File(tmp.root, "projects.json"), File(tmp.root, "home"), fixedNow)

    @Test fun corruptProjectsFileIsPreservedAndRestoredFromBackup() {
        val s = store()
        val created = s.create("Kitap")
        assertTrue(File(tmp.root, "projects.json.bak").isFile)

        File(tmp.root, "projects.json").writeText("{bozuk")
        assertEquals(listOf(created), s.list())

        val preserved = File(tmp.root, "projects.json.corrupt-20261212-120000")
        assertTrue(preserved.isFile)
        assertEquals("{bozuk", preserved.readText())
        assertEquals(listOf(created), store().list())

        val notice = s.corruption.value
        assertEquals("projects.json", notice?.fileName)
        assertEquals(preserved.name, notice?.preservedName)
        assertEquals(true, notice?.restoredFromBackup)
        s.acknowledgeCorruption()
        assertNull(s.corruption.value)
    }

    /** Review 2: an IOException while READING is not corruption — the file stays untouched. */
    @Test fun ioReadFailureLeavesTheFileUntouched() {
        File(tmp.root, "projects.json").mkdir()
        File(tmp.root, "projects.json.bak").writeText("sentinel")
        val s = store()
        assertTrue(s.list().isEmpty())
        assertTrue(File(tmp.root, "projects.json").isDirectory)
        assertEquals("sentinel", File(tmp.root, "projects.json.bak").readText())
        assertTrue(tmp.root.listFiles()!!.none { it.name.contains(".corrupt-") })
        assertNull(s.corruption.value)
    }

    /**
     * Review 2: the corrupt bytes must survive somewhere — at the primary, or under a preserved
     * `<name>.corrupt-*` name — even when the first-choice preserved target is blocked.
     */
    @Test fun blockedPreservedTargetKeepsTheCorruptCopy() {
        val blocked = File(tmp.root, "projects.json.corrupt-20261212-120000")
        blocked.mkdir()
        File(blocked, "occupant.txt").writeText("x")
        File(tmp.root, "projects.json").writeText("{bozuk")
        val s = store()
        assertTrue(s.list().isEmpty())
        val kept =
            listOfNotNull(File(tmp.root, "projects.json").takeIf { it.isFile }) +
                tmp.root.listFiles()!!.filter { it.isFile && it.name.contains(".corrupt-") }
        assertTrue(kept.any { it.readText() == "{bozuk" })
    }

    /** Review 4: a missing primary with a valid .bak restores again instead of reading empty. */
    @Test fun missingPrimaryRestoresFromBackup() {
        val created = store().create("Kitap")
        File(tmp.root, "projects.json").delete()
        assertEquals(listOf(created), store().list())
        assertTrue(File(tmp.root, "projects.json").isFile)
    }

    @Test fun corruptProjectsFileWithoutBackupReadsEmptyButIsPreserved() {
        File(tmp.root, "projects.json").writeText("{bozuk")
        val s = store()
        assertTrue(s.list().isEmpty())
        assertEquals("{bozuk", File(tmp.root, "projects.json.corrupt-20261212-120000").readText())
        assertEquals(false, s.corruption.value?.restoredFromBackup)
    }
}
