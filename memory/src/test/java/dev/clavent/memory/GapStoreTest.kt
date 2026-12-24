package dev.clavent.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The app's side of the book of gaps (ADR-0108); `engine/test/gaps.test.mjs` writes the same fixture. */
class GapStoreTest {
    @get:Rule val temp = TemporaryFolder()

    private val fixture = File("../engine/test/fixtures/gaps/gaps.json")
    private val day = 86_400_000L
    private val at = 1_797_757_200_000L

    private fun store(book: String = fixture.readText()): GapStore {
        File(temp.root, "gaps.json").writeText(book)
        return GapStore(temp.root) { at + day }
    }

    private fun gap(
        needs: GapNeeds = GapNeeds.TOOL,
        misses: List<Long> = listOf(10),
        hits: List<Long> = emptyList(),
    ) = Gap("a", "Fişi bölmek", needs, "Fişi okuyan araç", misses = misses, hits = hits, lastAt = 10)

    @Test fun `the engine's book is read, newest first`() {
        val gaps = store().all()
        assertEquals(
            listOf("E-postadaki bileti bulmak", "Otobüsün kaç dakikaya geleceği", "Nöbetçi eczaneyi bulmak", "Şifreyle bir siteye girmek"),
            gaps.map { it.name },
        )
        assertEquals(listOf(GapStanding.NEEDS_APP, GapStanding.NEEDS_USER, GapStanding.WORKS, GapStanding.NEVER), gaps.map { it.standing })
        assertEquals(GapWay("Bildirimlerde aradım", "bildirim silinmiş"), gaps[0].tried[0])
        assertEquals(listOf(at - 4 * day, at), gaps[0].misses)
        assertEquals("app_access", gaps[1].grant)
        assertEquals(at - 2 * day, gaps[2].worksSince)
    }

    @Test fun `one good end is not yet a closed gap and a later miss opens it again`() {
        assertEquals(GapStanding.WORKED_ONCE, gap(hits = listOf(20)).standing)
        assertNull(gap(hits = listOf(20)).worksSince)
        assertEquals(GapStanding.WORKS, gap(hits = listOf(20, 30)).standing)
        assertEquals(GapStanding.NEEDS_TOOL, gap(misses = listOf(10, 40), hits = listOf(20, 30)).standing)
    }

    @Test fun `a broken book, unknown kinds and gaps without a day are left out`() {
        assertTrue(store("{\"gaps\":[{\"id\":").all().isEmpty())
        val ok = """{"id":"2","name":"b","needs":"tool","missing":"c","misses":[$at],"hits":[],"lastAt":$at}"""
        assertEquals(
            listOf("2"),
            store(
                """{"gaps":[7,{"id":"1","name":"a","needs":"later","missing":"c","misses":[1],"lastAt":$at},$ok,
                    {"id":"3","name":"a","needs":"app","missing":"c","misses":[],"lastAt":$at}]}""",
            ).all().map { it.id },
        )
    }

    @Test fun `deleting writes only the app's file`() {
        val store = store()
        val gone = store.all().first()
        assertTrue(store.forget(gone.id))
        assertFalse("not there any more", store.forget(gone.id))
        assertFalse(store.all().any { it.id == gone.id })
        store.setEnabled(false)
        assertFalse(store.enabled)
        assertEquals("what was written stays", 3, store.all().size)
        store.clear()
        assertTrue(store.all().isEmpty())
        assertEquals(fixture.readText(), File(temp.root, "gaps.json").readText())
    }
}
