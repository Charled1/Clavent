package dev.clavent.ui

import dev.clavent.ledger.LedgerBasis
import dev.clavent.ledger.LedgerEntry
import dev.clavent.social.Network
import dev.clavent.social.Post
import dev.clavent.social.PostState
import dev.clavent.tools.calendar.CalEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class AreaFactsTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L

    private fun post(
        id: String,
        state: PostState,
        at: Long,
        done: Long? = null,
    ) = Post(id, Network.X, "metin", subject = "konu", at = at, state = state, done = done)

    @Test
    fun theWeekCountsOnlyWhatReallyWentOut() {
        val week =
            postWeek(
                listOf(
                    post("a", PostState.SENT, now - 30 * hour, now - 29 * hour),
                    post("eski", PostState.SENT, now - 400 * hour, now - 400 * hour),
                    post("belirsiz", PostState.UNSURE, now - hour),
                    post("sonra", PostState.WAITING, now + 5 * hour),
                    post("once", PostState.TOLD, now + hour),
                    post("sen", PostState.READY, now),
                ),
                now,
            )
        assertEquals(1, week.sent)
        assertEquals("once", week.next?.id)
        assertEquals(1, week.yours)
        assertNull(postWeek(emptyList(), now).next)
    }

    private fun did(
        id: String,
        who: String?,
        at: Long,
        looked: Boolean = false,
    ) = LedgerEntry(id, Instant.ofEpochMilli(at), who, "x", id, LedgerBasis.YOU, looked = looked)

    @Test
    fun anAreaTellsItsOwnCrewsWorkNewestFirst() {
        val all = listOf(did("1", "koc", 1), did("2", "yazar", 2), did("3", "koc", 3), did("4", "koc", 4, looked = true), did("5", null, 5))
        assertEquals(listOf("3", "1"), lastWork(all, listOf("koc")).map { it.id })
        assertEquals(listOf("4"), lastWork(all.filter { it.looked }, listOf("koc")).map { it.id })
        assertEquals(emptyList<LedgerEntry>(), lastWork(all, listOf("spiker")))
    }

    @Test
    fun theDayShowsWhatIsNotOverYet() {
        val rows =
            restOfDay(
                listOf(
                    CalEvent("bitti", now - 2 * hour, now - hour, false, null),
                    CalEvent("sonra", now + 2 * hour, now + 3 * hour, false, null),
                    CalEvent("sürüyor", now - hour, now + hour, false, null),
                    CalEvent("bayram", now - 9 * hour, now, true, null),
                ),
                now,
                { "saat" },
                "Tüm gün",
            )
        assertEquals(listOf("bayram" to "Tüm gün", "sürüyor" to "saat", "sonra" to "saat"), rows.map { it.what to it.side })
    }
}
