package dev.clavent.futures

import dev.clavent.futures.PaperCouncil.Check
import dev.clavent.futures.PaperCouncil.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PaperCouncilTest {
    @get:Rule val dir = TemporaryFolder()
    private val idea = PaperCouncil.Idea("a", "demo", "TEST", Side.LONG, 1, 100)
    private val all = Seat.entries.map { Ballot(it, true) }

    private fun send(
        votes: List<Ballot> = all,
        approved: PaperCouncil.Idea? = idea,
        checks: Set<Check> = Check.entries.toSet(),
        quote: Long = 200,
        now: Long = 50,
    ) = PaperCouncil.simulate(dir.root, idea, approved, votes, checks, quote, now)

    @Test fun vetoChangesTheOldDecision() {
        val missing = all.filterNot { it.seat == Seat.RISK }
        for (votes in listOf(missing, missing + Ballot(Seat.RISK, false), missing + Ballot(Seat.RISK, null))) {
            assertTrue(Council.passed(votes))
            assertEquals(Result.RISK, send(votes))
        }
        assertEquals(Result.VOTES, send(all.take(2)))
        assertEquals(Result.RISK, send(all + Ballot(Seat.RISK, false)))
    }

    @Test fun limitsAndApprovalAreIndependentOfVotes() {
        for (c in Check.entries) assertEquals(Result.LIMIT, send(checks = Check.entries.toSet() - c))
        assertEquals(Result.STALE, send(quote = 50))
        assertEquals(Result.APPROVAL, send(now = 100))
        for (changed in listOf(null, idea.copy(units = 2), idea.copy(account = "b"), idea.copy(side = Side.SHORT), idea.copy(expires = 110))) {
            assertEquals(Result.APPROVAL, send(approved = changed))
        }
        assertEquals(0, dir.root.listFiles()!!.size)
    }

    @Test fun lostReceiptCannotCreateAnotherOrder() {
        assertEquals(Result.RECORDED, send(all.take(3)))
        assertEquals(Result.DUPLICATE, send())
        assertEquals(1, dir.root.listFiles()!!.size)
    }
}
