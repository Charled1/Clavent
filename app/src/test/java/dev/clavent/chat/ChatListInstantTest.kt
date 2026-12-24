package dev.clavent.chat

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The drawer used to re-read and re-parse every dsh transcript on each open (3-4 s on device). The persisted
 * session index must answer the listing instead: these tests corrupt transcript bytes (same length, same
 * mtime, so the file stamp still validates) and require the indexed titles to come back untouched.
 */
class ChatListInstantTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun dir() = File(tmp.root, "dsh-log")

    private fun userEvent(
        text: String,
        seq: Long,
    ) = buildJsonObject {
        put("type", "user/message")
        put("seq", seq)
        put(
            "data",
            buildJsonObject {
                put("id", "m-$seq")
                putJsonObject("source") { put("kind", "user") }
                put("content", text)
            },
        )
    }

    private fun titleEvent(
        title: String,
        seq: Long,
    ) = buildJsonObject {
        put("type", "session/title")
        put("seq", seq)
        put("data", buildJsonObject { put("title", title) })
    }

    private fun fillerEvent(
        seq: Long,
        text: String,
    ) = buildJsonObject {
        put("type", "assistant/text")
        put("seq", seq)
        put("data", buildJsonObject { put("text", text) })
    }

    /** Rewrites [file] with [to] in place of [from] (same length) and restores its mtime: the stamp still validates. */
    private fun flipPreservingStamp(
        file: File,
        from: String,
        to: String,
    ) {
        require(from.length == to.length && from.length > 1) { "flip needs equal-length strings" }
        val mtime = file.lastModified()
        val text = file.readText()
        require(text.contains(from)) { "expected $from in ${file.name}" }
        file.writeText(text.replace(from, to, ignoreCase = false))
        check(file.length() == text.toByteArray(Charsets.UTF_8).size.toLong()) { "length changed" }
        check(file.setLastModified(mtime)) { "mtime restore failed" }
    }

    @Test fun indexUpdatedOnCreateTitleNewMessageAndDelete() {
        val dsh = DshHistory(dir())
        dsh.append("s1", userEvent("Ilk soru", 1))
        assertEquals("Ilk soru", DshHistory(dir()).sessions().single().title)

        // Title arrives, then a new message: the listing tracks both (and re-persists the current stamp).
        dsh.append("s1", titleEvent("IndexedTitle", 2))
        dsh.append("s1", userEvent("Ikinci soru", 3))
        val file = File(dir(), "s1.jsonl")
        val entry = DshHistory(dir()).sessions().single()
        assertEquals("IndexedTitle", entry.title)
        assertEquals(file.lastModified(), entry.modified)

        // With the stamp persisted, corrupting the transcript bytes must not change the listed title.
        flipPreservingStamp(file, "IndexedTitle", "XndexedTitle")
        val title = DshHistory(dir()).sessions().single().title
        assertEquals("index answers, the transcript is not re-read", "IndexedTitle", title)

        DshHistory(dir()).delete("s1")
        assertTrue("deleted chat leaves the index too", DshHistory(dir()).sessions().isEmpty())
        assertTrue("index file is persisted", File(dir(), "session-index.json").isFile)
    }

    @Test fun openPathWith300SessionsReadsOnlyTheIndex() {
        val started = System.currentTimeMillis()
        val dsh = DshHistory(dir())
        for (i in 1..SESSION_COUNT) {
            val id = "s$i"
            dsh.append(id, userEvent("Question number $i", 1))
            // Written at once: 12 000 single appends were 90 s of test time and are not what is measured.
            File(dir(), "$id.jsonl").appendText(
                (1..FILLER_EVENTS).joinToString("") { j ->
                    "${fillerEvent(j.toLong() + 1, "Filler text for session $i event $j ".repeat(FILLER_REPEAT))}\n"
                },
            )
            dsh.append(id, titleEvent("Session title number $i", FILLER_EVENTS.toLong() + 2))
        }
        println("CHATLIST_BUILD_MS=${System.currentTimeMillis() - started}")

        // Before: a cold listing scans and parses every transcript.
        File(dir(), "session-index.json").delete()
        val scanStart = System.currentTimeMillis()
        val scanned = DshHistory(dir()).sessions()
        val scanMs = System.currentTimeMillis() - scanStart
        println("CHATLIST_SCAN_MS=$scanMs")
        assertEquals(SESSION_COUNT, scanned.size)

        // The scan must have rebuilt the index; now corrupt every title in place (stamp preserved).
        assertTrue(File(dir(), "session-index.json").isFile)
        dir().listFiles { f -> f.extension == "jsonl" }!!.forEach { f ->
            flipPreservingStamp(f, "Session title number", "Xession title number")
        }

        val indexStart = System.currentTimeMillis()
        val indexed = DshHistory(dir()).sessions()
        val indexMs = System.currentTimeMillis() - indexStart
        println("CHATLIST_INDEX_MS=$indexMs")
        assertEquals(SESSION_COUNT, indexed.size)
        assertTrue(
            "titles come from the index, not from re-read transcripts",
            indexed.all { it.title.startsWith("Session title") },
        )
        assertTrue("index open took ${indexMs}ms, scan took ${scanMs}ms", indexMs < scanMs)
        assertTrue("index open took ${indexMs}ms for $SESSION_COUNT sessions", indexMs < INDEX_BUDGET_MS)
    }

    @Test fun listingFlowSeededFromDiskAndUpdatesOnRenameAndDelete() {
        val dshDir = dir()
        val dsh = DshHistory(dshDir)
        dsh.append("s1", userEvent("Merhaba", 1))
        dsh.append("s2", userEvent("Selam", 2))
        val meta = File(tmp.root, "meta.properties")
        val h = ChatHistory(meta, dsh)
        val listed = h.listing()
        assertEquals(setOf("s1", "s2"), listed.first.map { it.id }.toSet())
        assertEquals(listed, h.listingState.value)

        h.rename("s1", "New name")
        assertEquals("New name", h.listingState.value!!.first.first { it.id == "s1" }.title)

        // A fresh history (app restart) is seeded from disk before any listing() reconcile runs.
        val fresh = ChatHistory(meta, DshHistory(dshDir))
        val seed = fresh.listingState.value
        assertNotNull("seeded from the persisted index", seed)
        assertEquals("New name", seed!!.first.first { it.id == "s1" }.title)
        assertEquals(seed.first.map { it.id }.toSet(), fresh.listing().first.map { it.id }.toSet())

        fresh.delete("s1")
        assertTrue(fresh.listingState.value!!.first.none { it.id == "s1" })
        assertTrue(fresh.listing().first.none { it.id == "s1" })
    }

    @Test fun legacyChatsAreIndexedSeededAndNotReRead() {
        val home = tmp.newFolder("root")
        val legacyDir = File(home, ".claude/projects/-root").apply { mkdirs() }
        val id = "3f8a2c1e-0000-4000-8000-000000000001"
        val file = File(legacyDir, "$id.jsonl")
        file.writeText("""{"type":"user","message":{"role":"user","content":[{"type":"text","text":"oyunu aç"}]}}""")
        val meta = File(tmp.root, "meta.properties")
        val h = ChatHistory(meta, legacyHome = home)
        assertEquals("oyunu aç", h.listing().first.single().title)
        assertTrue("legacy index persisted", File(tmp.root, "meta.properties.index.properties").isFile)

        flipPreservingStamp(file, "oyunu aç", "xyunu aç")
        val fresh = ChatHistory(meta, legacyHome = home)
        assertEquals("seeded from the legacy index", "oyunu aç", fresh.listingState.value!!.first.single().title)
        assertEquals("oyunu aç", fresh.listing().first.single().title)
    }

    @Test fun drawerReadsTheSeededFlowNotLocalState() {
        val drawer = File("src/main/java/dev/clavent/ui/chat/ChatDrawer.kt").readText()
        assertTrue("listingState.collectAsState()" in drawer)
        assertTrue("timedListingStage(\"listing\")" in drawer)
        assertFalse("var entries by remember" in drawer)
    }

    private companion object {
        const val SESSION_COUNT = 300
        const val FILLER_EVENTS = 40
        const val FILLER_REPEAT = 30
        const val INDEX_BUDGET_MS = 1_000L
    }
}
