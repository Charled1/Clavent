package dev.clavent.signal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MindStoreBackupTest {
    @get:Rule val temp = TemporaryFolder()

    private fun store(
        dir: File,
        key: String,
    ) = MindStore(dir, { key + it }, {
        check(it.startsWith(key)) { "another phone's key" }
        it.removePrefix(key)
    })

    @Test fun `what it knows of the user moves to a phone with another key`() {
        val old = temp.newFolder("old")
        val new = temp.newFolder("new")
        val before = store(old, "A:").update { it.copy(askedFor = "x", wakes = listOf(Wake(1, night = true, spoke = false))) }
        store(old, "A:").export(File(new, MindStore.EXPORT))

        assertEquals(before, store(new, "B:").open())
        assertFalse("the readable copy is gone", File(new, MindStore.EXPORT).exists())
        assertEquals("and it is sealed with the new key", before, store(new, "B:").open())
    }

    @Test fun `nothing is written while there is nothing to tell and a broken copy changes nothing`() {
        val dir = temp.newFolder("empty")
        val copy = File(dir, "out/${MindStore.EXPORT}")
        store(dir, "A:").export(copy)
        assertFalse(copy.exists())

        val kept = store(dir, "A:").update { it.copy(askedFor = "kept") }
        File(dir, MindStore.EXPORT).writeText("{ broken")
        assertEquals(kept, store(dir, "A:").open())
    }
}
