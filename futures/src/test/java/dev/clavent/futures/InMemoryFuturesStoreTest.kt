package dev.clavent.futures

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InMemoryFuturesStoreTest {
    @Test fun `paper quota reservation is atomic`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            val results =
                listOf(
                    async { store.reservePaperAnalysis("ctx", 1L, 1) },
                    async { store.reservePaperAnalysis("ctx", 1L, 1) },
                ).awaitAll()
            assertEquals(1, results.count { it != null })
            val reservation = results.filterNotNull().single()
            assertTrue(store.consumePaperReservation(reservation))
            assertFalse(store.consumePaperReservation(reservation))
            assertNotNull(store.reservePaperAnalysis("ctx", 1L, 1))
        }

    @Test fun `successful paper open atomically consumes its quota reservation`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            val reservation = store.reservePaperAnalysis("ctx", 1L, 1)!!
            val position =
                Position("paper", Kind.PAPER, null, "BTCUSDT", Side.LONG, 100.0, 1.0, 95.0, 110.0, 1L, 1L, contextId = "ctx")
            assertTrue(store.savePaperAnalysis(position, 1, reservation))
            assertEquals(1, store.paperAnalysesToday("ctx", 1L))
            assertNull(store.reservePaperAnalysis("ctx", 1L, 1))
            assertFalse(store.savePaperAnalysis(position.copy(id = "paper-2"), 1, reservation))
        }

    @Test fun `completed scan keeps one quota slot and cannot complete twice`() {
        val store = InMemoryFuturesStore()
        val reservation = store.reservePaperAnalysis("ctx", 1L, 1)!!
        assertTrue(store.completeScanAnalysis(reservation))
        assertFalse(store.completeScanAnalysis(reservation))
        assertEquals(1, store.paperAnalysesToday("ctx", 1L))
        assertTrue(store.journal(10).single().text == SCAN_ANALYSIS_TEXT)
    }

    @Test fun `each saved card bumps the change counter the open screen listens to`() {
        val store = InMemoryFuturesStore()
        val start = store.changes.value
        store.saveCard(Card.NewRule("live-1", "L1"))
        assertTrue(store.changes.value > start)
        val afterFirst = store.changes.value
        store.saveCard(Card.NewRule("live-2", "L2"))
        assertTrue(store.changes.value > afterFirst)
    }

    @Test fun `scanner and paper positions share context and day quota`() {
        val store = InMemoryFuturesStore()
        store.appendJournal(JournalLine("scan", 1L, JournalEvent.SYSTEM, Kind.PAPER, SCAN_ANALYSIS_TEXT, contextId = "ctx"))
        store.appendJournal(JournalLine("other", 1L, JournalEvent.SYSTEM, Kind.PAPER, SCAN_ANALYSIS_TEXT, contextId = "other"))
        assertEquals(1, store.paperAnalysesToday("ctx", 1L))
        assertNull(store.reservePaperAnalysis("ctx", 1L, 1))
        assertNotNull(store.reservePaperAnalysis("free", 1L, 1))
    }

    private fun proposal(
        id: String,
        createdAt: Long,
        status: ProposalStatus,
    ) = Proposal(
        id = id,
        source = Source.SCAN,
        symbol = "BTCUSDT",
        side = Side.LONG,
        entry = 100.0,
        stop = 95.0,
        tp = 110.0,
        invalidation = 90.0,
        setup = "setup",
        reasoning = "reasoning",
        drawings = emptyList(),
        indicators = emptyMap(),
        lessonsUsed = emptyList(),
        createdAt = createdAt,
        expiresAt = createdAt + Proposal.VALID_FOR_MS,
        gate = GateResult(true, emptyList(), emptyList(), emptyList(), null),
        status = status,
    )

    @Test fun `visible proposals are the bounded recent window plus every open and pending row`() {
        val store = InMemoryFuturesStore()
        repeat(150) { index -> store.saveProposal(proposal("settled-$index", 10_000L + index, ProposalStatus.EXPIRED)) }
        store.saveProposal(proposal("old-pending", 1L, ProposalStatus.PENDING))
        store.saveProposal(proposal("old-open", 2L, ProposalStatus.OPEN))
        val visible = store.visibleProposals(100)
        assertEquals(102, visible.size)
        assertEquals(visible.sortedByDescending { it.createdAt }, visible)
        assertTrue(visible.any { it.id == "old-pending" })
        assertTrue(visible.any { it.id == "old-open" })
        assertTrue(visible.any { it.id == "settled-149" })
        assertFalse(visible.any { it.id == "settled-0" })
    }

    @Test fun `proposal status pattern matches the stored json encoding`() {
        val jsonText =
            Json.encodeToString(
                kotlinx.serialization.serializer<Proposal>(),
                proposal("p-1", 1L, ProposalStatus.PENDING),
            )
        assertTrue(jsonText.contains(proposalStatusJsonPattern(ProposalStatus.PENDING)))
        assertFalse(jsonText.contains(proposalStatusJsonPattern(ProposalStatus.OPEN)))
    }

    @Test fun `taking a card consumes it exactly once`() {
        val store = InMemoryFuturesStore()
        val card = Card.NewRule("card-1", "L1")
        store.saveCard(card)
        assertEquals(card, store.takeCard(card.id))
        assertNull(store.takeCard(card.id))
        assertTrue(store.openCards().isEmpty())
    }
}
