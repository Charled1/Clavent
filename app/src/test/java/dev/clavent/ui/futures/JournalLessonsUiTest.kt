package dev.clavent.ui.futures

import dev.clavent.futures.ExitReason
import dev.clavent.futures.GateAction
import dev.clavent.futures.GateScoreRow
import dev.clavent.futures.GateVerdict
import dev.clavent.futures.GateVerdictKind
import dev.clavent.futures.Kind
import dev.clavent.futures.Lesson
import dev.clavent.futures.Position
import dev.clavent.futures.Side
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.util.Locale

class JournalLessonsUiTest {
    private val now: Long = Instant.parse("2026-12-15T12:00:00Z").toEpochMilli()
    private val day = 24 * 60 * 60_000L

    private fun position(
        id: String,
        kind: Kind = Kind.PAPER,
        r: Double? = 1.0,
        pnl: Double? = 10.0,
        closedAt: Long? = now,
    ): Position =
        Position(
            id = id,
            kind = kind,
            proposalId = null,
            symbol = "BTCUSDT",
            side = Side.LONG,
            entry = 100.0,
            qty = 2.0,
            stop = 95.0,
            tp = 110.0,
            openedAt = (closedAt ?: now) - 3_600_000L,
            lastCandleTime = closedAt ?: now,
            closedAt = closedAt,
            exit = 110.0,
            exitReason = if (closedAt == null) null else ExitReason.TP,
            pnl = pnl,
            r = r,
            setup = "trend_pullback",
        )

    @Test fun `deadline rounds up and never runs negative`() {
        assertEquals(0L, minutesUntilEntryDeadline(now - 1, now))
        assertEquals(0L, minutesUntilEntryDeadline(now, now))
        assertEquals(1L, minutesUntilEntryDeadline(now + 1, now))
        assertEquals(1L, minutesUntilEntryDeadline(now + 60_000, now))
        assertEquals(2L, minutesUntilEntryDeadline(now + 60_001, now))
    }

    @Test fun `journal prioritizes active exposure and keeps shadow separate`() {
        val shadow = position("s", Kind.SHADOW, closedAt = null)
        val real = position("r", Kind.REAL)
        assertEquals(Kind.PAPER, journalStartKind(emptyList()))
        assertEquals(Kind.SHADOW, journalStartKind(listOf(real, shadow)))
        assertEquals(Kind.REAL, journalStartKind(listOf(shadow, real.copy(closedAt = null))))
        assertEquals(listOf(real), knownClosed(listOf(real, shadow, position("bad", pnl = Double.NaN))))
    }

    @Test fun `prices round to six decimals without float artefacts`() {
        assertEquals("110.055", fmtPrice(110.05500000000001))
        assertEquals("0.000012", fmtPrice(0.00001234))
        assertEquals("10.36", fmtPrice(10.36))
        assertEquals("100", fmtPrice(100.0))
    }

    @Test fun `R values show two decimals with a sign and the R suffix`() {
        assertEquals("-1.04R", fmtR(-1.0447, Locale.US))
        assertEquals("+2.00R", fmtR(2.0, Locale.US))
        assertEquals("+1,50R", fmtR(1.5, Locale.forLanguageTag("tr")))
        assertEquals("0.00R", fmtR(0.0, Locale.US))
    }

    @Test fun `planned and unrealized R come from the trade levels`() {
        val p = position("a")
        assertEquals(2.0, plannedRr(p)!!, 1e-9)
        assertEquals(1.0, unrealizedR(p, 10.0)!!, 1e-9)
        assertNull(plannedRr(p.copy(stop = p.entry)))
        assertNull(unrealizedR(p.copy(stop = p.entry), 5.0))
    }

    @Test fun `setup names read as human words`() {
        assertEquals("Trend pullback", humanSetup("trend_pullback"))
        assertEquals("Trend devamı", humanSetup("trend devamı"))
        assertEquals("", humanSetup(null))
        assertEquals("", humanSetup("  "))
    }

    @Test fun `open minutes clamp at zero`() {
        assertEquals(90L, openMinutes(now - 90 * 60_000L, now))
        assertEquals(0L, openMinutes(now + 60_000L, now))
    }

    @Test fun `journal filter applies the kind to everything and the period to closed trades only`() {
        val positions =
            listOf(
                position("old-closed", closedAt = now - 31 * day),
                position("recent-closed", closedAt = now - day),
                position("old-open", closedAt = null).copy(openedAt = now - 40 * day),
                position("real", kind = Kind.REAL),
            )
        val filtered = filteredJournal(positions, JournalFilter(kind = Kind.PAPER, last30Days = true), now)
        assertEquals(listOf("recent-closed", "old-open"), filtered.map { it.id })
        val all = filteredJournal(positions, JournalFilter(), now)
        assertEquals(4, all.size)
    }

    @Test fun `summary counts wins, average R and total PnL over known closed trades`() {
        val closed =
            listOf(
                position("a", r = 2.0, pnl = 20.0),
                position("b", r = -1.0, pnl = -10.0),
                position("c", r = -1.0, pnl = -10.0, closedAt = null).copy(closedAt = now, pnl = null, r = null),
            )
        val summary = journalSummary(closed)
        assertEquals(2, summary.trades)
        assertEquals(0.5, summary.winRate, 1e-9)
        assertEquals(0.5, summary.avgR, 1e-9)
        assertEquals(10.0, summary.totalPnl, 1e-9)
        assertEquals(JournalSummary(0, 0.0, 0.0, 0.0), journalSummary(emptyList()))
    }

    @Test fun `closed trades group by Istanbul day, newest first, labelled today and yesterday`() {
        val groups =
            groupClosedByDay(
                listOf(
                    position("older", closedAt = Instant.parse("2026-12-10T10:00:00Z").toEpochMilli()),
                    position("today", closedAt = Instant.parse("2026-12-15T09:00:00Z").toEpochMilli()),
                    position("yesterday", closedAt = Instant.parse("2026-12-14T10:00:00Z").toEpochMilli()),
                    position("open", closedAt = null),
                ),
                now,
            )
        assertEquals(
            listOf(DayLabel.TODAY, DayLabel.YESTERDAY, DayLabel.DATE),
            groups.map { it.label },
        )
        assertEquals(LocalDate.of(2026, 12, 15), groups[0].day)
        assertEquals(LocalDate.of(2026, 12, 14), groups[1].day)
        assertEquals(listOf("today", "yesterday", "older"), groups.flatMap { it.positions }.map { it.id })
    }

    @Test fun `equity curves accumulate USDT or R from zero in close order`() {
        val positions =
            listOf(
                position("b", r = -1.0, pnl = -5.0, closedAt = now),
                position("a", r = 2.0, pnl = 10.0, closedAt = now - day),
                position("open", r = null, pnl = null, closedAt = null),
            )
        assertEquals(listOf(0.0, 10.0, 5.0), equityCurve(positions, CurveMode.USDT))
        assertEquals(listOf(0.0, 2.0, 1.0), equityCurve(positions, CurveMode.R))
        assertEquals(listOf(0.0), equityCurve(emptyList(), CurveMode.USDT))
        assertEquals(0.0 to 10.0, curveMinMax(equityCurve(positions, CurveMode.USDT)))
    }

    @Test fun `default lesson kind prefers real, then paper, then experiment`() {
        assertEquals(Kind.REAL, defaultLessonKind(listOf(position("r", kind = Kind.REAL))))
        assertEquals(Kind.PAPER, defaultLessonKind(listOf(position("p"))))
        assertEquals(Kind.EXPERIMENT, defaultLessonKind(listOf(position("e", kind = Kind.EXPERIMENT))))
        assertEquals(Kind.PAPER, defaultLessonKind(emptyList()))
        assertEquals(Kind.PAPER, defaultLessonKind(listOf(position("o", closedAt = null))))
    }

    @Test fun `kind counts only count known closed trades`() {
        val counts =
            lessonKindCounts(
                listOf(
                    position("a"),
                    position("b", kind = Kind.REAL),
                    position("c", closedAt = null),
                    position("d", r = null, pnl = null),
                ),
            )
        assertEquals(1, counts[Kind.PAPER])
        assertEquals(1, counts[Kind.REAL])
        assertEquals(0, counts[Kind.EXPERIMENT])
    }

    @Test fun `gate block share is the right-as-block fraction, absent without blocks`() {
        val row =
            GateScoreRow(
                rule = "L3",
                kind = Kind.PAPER,
                rightAsBlock = 2,
                partialAsBlock = 1,
                wrongAsBlock = 4,
                rightAsWarn = 3,
            )
        assertEquals(2.0 / 7.0, gateBlockShare(row)!!, 1e-9)
        assertNull(gateBlockShare(row.copy(rightAsBlock = 0, partialAsBlock = 0, wrongAsBlock = 0)))
    }

    private fun lesson(
        id: String,
        tradeId: String,
        createdAt: Long,
    ): Lesson =
        Lesson(
            id = id,
            tradeId = tradeId,
            kind = Kind.PAPER,
            symbol = "BTCUSDT",
            setup = "trend",
            text = "x",
            why = "y",
            tags = listOf(GateVerdict("L3", GateAction.BLOCK, GateVerdictKind.WRONG).rule),
            createdAt = createdAt,
            marketNote = "m",
        )

    @Test fun `distilled order puts the linked trade lesson first, then newest`() {
        val lessons =
            listOf(
                lesson("new", "t-new", now),
                lesson("linked", "t-linked", now - day),
                lesson("old", "t-old", now - 2 * day),
            )
        assertEquals(listOf("linked", "new", "old"), distilledOrder(lessons, "t-linked").map { it.id })
        assertEquals(listOf("new", "linked", "old"), distilledOrder(lessons, null).map { it.id })
        assertTrue(distilledOrder(emptyList(), "t").isEmpty())
    }
}
