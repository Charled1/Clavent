package dev.clavent.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The app's side of what the agent learned from failures (ADR-0083). The engine writes `lessons.json`, the app only
 * reads it and writes `lessons-control.json`; `engine/test/lessons.test.mjs` uses the same two fixture files.
 */
class LessonStoreTest {
    @get:Rule val temp = TemporaryFolder()

    private val fixtures = File("../engine/test/fixtures/lessons")
    private val learnedAt = 1_797_757_200_000L
    private var clock = learnedAt + 1

    private fun store(book: String? = File(fixtures, "lessons.json").readText()): LessonStore {
        if (book != null) File(temp.root, "lessons.json").writeText(book)
        return LessonStore(temp.root) { clock }
    }

    private val control get() = File(temp.root, "lessons-control.json")

    @Test fun `the engine's book is read`() {
        val legacy = File(fixtures, "lessons.json").readText()
        val method = """{"id":"m","kind":"method","tool":"archive_search","count":4,"wins":3,"lastAt":$learnedAt}"""
        val lessons = store(legacy.replaceFirst("[", "[$method,")).all()
        assertEquals(3, lessons.single { it.kind == LessonKind.METHOD }.wins)
        assertEquals(LessonKind.entries.toSet(), lessons.map { it.kind }.toSet())
        val site = lessons.single { it.kind == LessonKind.PLACE }
        assertEquals("web_fetch", site.tool)
        assertEquals("shop.example", site.where)
        assertEquals("browser_open", site.worked)
        assertEquals(2, site.count)
        assertEquals(learnedAt, site.lastAt)
        assertEquals(listOf("title", "start"), lessons.single { it.kind == LessonKind.ARGS }.workedWith)
        assertTrue(lessons.single { it.kind == LessonKind.TOLD }.say.startsWith("In this app tap"))
        assertEquals("", lessons.single { it.kind == LessonKind.BLOCKED }.where)
    }

    @Test fun `no book, a broken one and unknown entries give what can be read`() {
        assertTrue(store(book = null).all().isEmpty())
        assertTrue(store("{\"v\":1,\"lessons\":[{\"id\":").all().isEmpty())
        val mixed =
            """{"v":2,"lessons":[{"id":"1","kind":"later","tool":"x","lastAt":$learnedAt},7,
                {"id":"2","kind":"command","tool":"bash","where":"jq","lastAt":$learnedAt}]}"""
        assertEquals(listOf("2"), store(mixed).all().map { it.id })
    }

    @Test fun `a forgotten lesson is gone for both sides and the book is left to the engine`() {
        val store = store()
        val before = File(temp.root, "lessons.json").readText()
        val lesson = store.all().single { it.kind == LessonKind.COMMAND }
        store.forget(lesson.id)
        assertFalse(store.all().any { it.id == lesson.id })
        assertTrue(control.readText().contains(lesson.id))
        assertEquals(before, File(temp.root, "lessons.json").readText())
        repeat(LessonStore.MAX_FORGOTTEN + 5) { store.forget("id$it") }
        assertFalse("the oldest mark makes room", control.readText().contains(lesson.id))
    }

    @Test fun `forgetting everything keeps what is learned afterwards`() {
        val store = store()
        assertEquals(6, store.clear())
        assertTrue(store.all().isEmpty())
        File(temp.root, "lessons.json").writeText(
            """{"v":1,"lessons":[{"id":"old","kind":"command","tool":"bash","where":"jq","lastAt":$learnedAt},
                {"id":"new","kind":"command","tool":"bash","where":"git","lastAt":${clock + 1}}]}""",
        )
        assertEquals(listOf("new"), store.all().map { it.id })
    }

    @Test fun `the switch is kept and what was learned stays visible while it is off`() {
        val store = store()
        assertTrue(store.enabled)
        store.setEnabled(false)
        assertFalse(LessonStore(temp.root) { clock }.enabled)
        assertEquals(6, store.all().size)
    }

    @Test fun `the control file is the one the engine obeys`() {
        val store = store()
        clock = learnedAt
        store.clear()
        store.forget("fdfd806383c2")
        store.setEnabled(false)
        assertEquals(File(fixtures, "lessons-control.json").readText().trim(), control.readText())
    }

    @Test fun `a broken control file falls back to learning`() {
        val store = store()
        control.writeText("{")
        assertTrue(store.enabled)
        assertEquals(6, store.all().size)
    }
}
