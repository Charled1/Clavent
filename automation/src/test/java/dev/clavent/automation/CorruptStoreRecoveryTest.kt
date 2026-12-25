package dev.clavent.automation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

/** Report §4.8: a corrupt tasks/templates file is preserved with a timestamp, restored from .bak when valid. */
class CorruptStoreRecoveryTest {
    @get:Rule val tmp = TemporaryFolder()

    private val fixedNow: () -> Instant = { Instant.parse("2026-12-12T12:00:00Z") }

    private fun task() = AgentTask(name = "Sabah", prompt = "ozet", trigger = Trigger("manual"))

    @Test fun corruptTasksFileIsPreservedAndRestoredFromBackup() {
        val dir = tmp.newFolder("tasks-restore")
        val store = TaskStore(dir, fixedNow)
        val saved = task()
        store.save(listOf(saved))
        assertTrue(File(dir, "tasks.json.bak").isFile)

        File(dir, "tasks.json").writeText("{bozuk")
        assertEquals(listOf(saved), store.all())

        val preserved = File(dir, "tasks.json.corrupt-20261212-120000")
        assertTrue(preserved.isFile)
        assertEquals("{bozuk", preserved.readText())
        assertEquals(listOf(saved), TaskStore(dir, fixedNow).all())

        val notice = store.corruption.value
        assertEquals("tasks.json", notice?.fileName)
        assertEquals(preserved.name, notice?.preservedName)
        assertEquals(true, notice?.restoredFromBackup)
        store.acknowledgeCorruption()
        assertNull(store.corruption.value)
    }

    @Test fun corruptTasksFileWithoutBackupReadsEmptyButIsPreserved() {
        val dir = tmp.newFolder("tasks-lost")
        File(dir, "tasks.json").writeText("{bozuk")
        val store = TaskStore(dir, fixedNow)
        assertTrue(store.all().isEmpty())
        assertFalse(File(dir, "tasks.json").exists())
        assertEquals("{bozuk", File(dir, "tasks.json.corrupt-20261212-120000").readText())
        assertEquals(false, store.corruption.value?.restoredFromBackup)
    }

    @Test fun corruptTemplatesFileIsPreservedAndRestoredFromBackup() {
        val dir = tmp.newFolder("templates-restore")
        val store = TemplateStore(dir, fixedNow)
        val saved = TaskTemplate(id = "t1", name = "Zincir", steps = listOf(TaskStep("a", "1"), TaskStep("b", "2")))
        store.save(listOf(saved))
        assertTrue(File(dir, "templates.json.bak").isFile)

        File(dir, "templates.json").writeText("{bozuk")
        assertEquals(listOf(saved), store.all())
        assertEquals("{bozuk", File(dir, "templates.json.corrupt-20261212-120000").readText())
        assertEquals(true, store.corruption.value?.restoredFromBackup)
    }

    /** Review 2: an IOException while READING is not corruption — no move-aside, no restore, file untouched. */
    @Test fun ioReadFailureLeavesTheFileUntouched() {
        val dir = tmp.newFolder("tasks-io-read")
        File(dir, "tasks.json").mkdir()
        File(dir, "tasks.json.bak").writeText("sentinel")
        val store = TaskStore(dir, fixedNow)
        assertTrue(store.all().isEmpty())
        assertTrue(File(dir, "tasks.json").isDirectory)
        assertEquals("sentinel", File(dir, "tasks.json.bak").readText())
        assertTrue(dir.listFiles()!!.none { it.name.contains(".corrupt-") })
        assertNull(store.corruption.value)
    }

    /**
     * Review 2: the corrupt bytes must survive somewhere — at the primary, or under a preserved
     * `<name>.corrupt-*` name — even when the first-choice preserved target is blocked.
     */
    @Test fun blockedPreservedTargetKeepsTheCorruptCopy() {
        val dir = tmp.newFolder("tasks-preserve-blocked")
        val blocked = File(dir, "tasks.json.corrupt-20261212-120000")
        blocked.mkdir()
        File(blocked, "occupant.txt").writeText("x")
        File(dir, "tasks.json").writeText("{bozuk")
        val store = TaskStore(dir, fixedNow)
        assertTrue(store.all().isEmpty())
        val kept =
            listOfNotNull(File(dir, "tasks.json").takeIf { it.isFile }) +
                dir.listFiles()!!.filter { it.isFile && it.name.contains(".corrupt-") }
        assertTrue(kept.any { it.readText() == "{bozuk" })
    }

    /**
     * Review 4: a valid .bak whose restore write fails still yields its data (not "no backup"), the .bak
     * stays intact, and a later read (primary missing) restores it again once writes work.
     */
    @Test fun restoreWriteFailureReturnsBackupDataAndKeepsBackup() {
        val dir = tmp.newFolder("restore-write-fails")
        val file = File(dir, "things.json")
        file.writeText("{bozuk")
        File(dir, "things.json.bak").writeText("a\nb")
        val notice = MutableStateFlow<CorruptStoreNotice?>(null)
        val decode: (String) -> List<String> = { s ->
            if (s.startsWith("{")) {
                throw SerializationException("bad")
            } else {
                s.lines().filter { it.isNotEmpty() }
            }
        }
        val failing = CorruptJsonRecovery(decode) { throw java.io.IOException("disk full") }
        assertEquals(listOf("a", "b"), failing.readList(file, Instant.parse("2026-12-12T12:00:00Z"), notice))
        assertEquals(true, notice.value?.restoredFromBackup)
        assertEquals("a\nb", File(dir, "things.json.bak").readText())
        assertTrue(File(dir, "things.json.corrupt-20261212-120000").isFile)

        val working = CorruptJsonRecovery(decode) { it.joinToString("\n") }
        assertEquals(listOf("a", "b"), working.readList(file, Instant.parse("2026-12-12T12:00:00Z"), notice))
        assertEquals(listOf("a", "b"), decode(file.readText()))
    }

    /** Review 4: a save must not mirror an undecodable primary over the last good .bak. */
    @Test fun saveDoesNotMirrorAnUndecodablePrimaryOverTheBackup() {
        val dir = tmp.newFolder("save-guard")
        val file = File(dir, "things.json")
        File(dir, "things.json.bak").writeText("good")
        val decode: (String) -> List<String> = { s ->
            if (s.startsWith("{")) throw SerializationException("bad") else listOf(s)
        }
        val recovery = CorruptJsonRecovery(decode) { "{" }
        recovery.saveList(file, listOf("x"))
        assertEquals("{", file.readText())
        assertEquals("good", File(dir, "things.json.bak").readText())
    }

    @Test fun corruptFileAndCorruptBackupReadEmptyAndKeepBoth() {
        val dir = tmp.newFolder("tasks-both-corrupt")
        File(dir, "tasks.json").writeText("{bozuk-ana")
        File(dir, "tasks.json.bak").writeText("{bozuk-yedek")
        val store = TaskStore(dir, fixedNow)
        assertTrue(store.all().isEmpty())
        assertEquals("{bozuk-ana", File(dir, "tasks.json.corrupt-20261212-120000").readText())
        assertEquals("{bozuk-yedek", File(dir, "tasks.json.bak").readText())
        assertEquals(false, store.corruption.value?.restoredFromBackup)
    }
}
