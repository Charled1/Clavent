package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Vadeli Kokpit (user pick 2026-11-29, reports/vadeli-kokpit2.html): the pure parts behind the new screen. */
class CockpitTest {
    private fun coin(
        s: String,
        o: ScanOutcome,
    ) = ScanCoin(s, o)

    private fun pos(
        id: String,
        kind: Kind = Kind.PAPER,
        side: Side = Side.LONG,
        openedAt: Long = 0,
        closedAt: Long? = null,
        pnl: Double? = null,
        r: Double? = null,
        proposalId: String? = null,
    ) = Position(id, kind, proposalId, "SOLUSDT", side, 100.0, 1.0, 95.0, 110.0, openedAt, 0, closedAt = closedAt, pnl = pnl, r = r)

    @Test
    fun radar_stage_follows_how_far_a_coin_got_through_the_filter() {
        assertEquals(0, Cockpit.stage(ScanOutcome.NO_DATA))
        assertEquals(1, Cockpit.stage(ScanOutcome.TREND_FLAT))
        assertEquals(1, Cockpit.stage(ScanOutcome.BTC_DOWN))
        assertEquals(2, Cockpit.stage(ScanOutcome.FAR_FROM_EMA))
        assertEquals(2, Cockpit.stage(ScanOutcome.BAD_EMA))
        assertEquals(3, Cockpit.stage(ScanOutcome.NO_SETUP))
        assertEquals(3, Cockpit.stage(ScanOutcome.BLOCKED))
        assertEquals(4, Cockpit.stage(ScanOutcome.PROPOSED))
        assertEquals(4, Cockpit.stage(ScanOutcome.PAPER))
    }

    @Test
    fun funnel_counts_coins_past_each_step_and_skips_the_limit_line() {
        val f =
            Cockpit.funnel(
                listOf(
                    coin("A", ScanOutcome.NO_DATA),
                    coin("B", ScanOutcome.TREND_FLAT),
                    coin("C", ScanOutcome.FAR_FROM_EMA),
                    coin("D", ScanOutcome.NO_SETUP),
                    coin("E", ScanOutcome.PROPOSED),
                    coin("", ScanOutcome.LIMIT),
                ),
            )
        assertEquals(Cockpit.Funnel(total = 5, trend = 3, candidates = 2, proposals = 1), f)
    }

    @Test
    fun grid_puts_the_closest_coins_first() {
        val g = Cockpit.grid(listOf(coin("A", ScanOutcome.TREND_FLAT), coin("B", ScanOutcome.PROPOSED), coin("C", ScanOutcome.NO_SETUP)))
        assertEquals(listOf("B", "C", "A"), g.map { it.symbol })
    }

    @Test
    fun timeline_is_newest_first_and_folds_quiet_scans() {
        val scans =
            listOf(
                FeedItem.Scan(10, 20, 0, "s1"),
                FeedItem.Scan(20, 20, 0, "s2"),
                FeedItem.Scan(30, 20, 1, "s3"),
                FeedItem.Scan(40, 20, 0, "s4"),
            )
        val opened = pos("p1", openedAt = 25)
        val t = Cockpit.timeline(scans, emptyList(), listOf(opened))
        assertEquals(
            listOf("quiet:1", "hit:30", "opened:p1", "quiet:2"),
            t.map {
                when (it) {
                    is Cockpit.Event.Quiet -> "quiet:${it.count}"
                    is Cockpit.Event.ScanHit -> "hit:${it.scan.at}"
                    is Cockpit.Event.Opened -> "opened:${it.position.id}"
                    is Cockpit.Event.Closed -> "closed:${it.position.id}"
                    is Cockpit.Event.Suggested -> "proposal:${it.proposal.id}"
                }
            },
        )
    }

    @Test
    fun a_closed_position_shows_both_its_open_and_its_close() {
        val t = Cockpit.timeline(emptyList(), emptyList(), listOf(pos("p", openedAt = 5, closedAt = 9, pnl = -3.0)))
        assertTrue(t[0] is Cockpit.Event.Closed && t[1] is Cockpit.Event.Opened)
    }

    @Test
    fun price_bar_places_stop_at_zero_and_take_profit_at_one_for_both_sides() {
        assertEquals(0.5, Cockpit.barFraction(stop = 90.0, tp = 110.0, price = 100.0), 1e-9)
        assertEquals(0.25, Cockpit.barFraction(stop = 110.0, tp = 90.0, price = 105.0), 1e-9)
        assertEquals(1.0, Cockpit.barFraction(stop = 90.0, tp = 110.0, price = 130.0), 1e-9)
    }

    @Test
    fun thesis_checks_read_the_latest_scan_and_the_invalidation_level() {
        val checks = Cockpit.thesis(Side.LONG, latest = coin("SOLUSDT", ScanOutcome.NO_SETUP), price = 102.0, invalidation = 100.0)
        assertEquals(listOf(Cockpit.Check.TREND to true, Cockpit.Check.BTC to true), checks.flags)
        assertEquals(1.96, checks.roomPct!!, 0.01)
        val broken = Cockpit.thesis(Side.LONG, latest = coin("SOLUSDT", ScanOutcome.BTC_DOWN), price = 102.0, invalidation = null)
        assertEquals(false, broken.flags.toMap()[Cockpit.Check.BTC])
        assertNull(broken.roomPct)
        assertTrue(Cockpit.thesis(Side.LONG, latest = null, price = 102.0, invalidation = null).flags.isEmpty())
    }

    @Test
    fun next_scan_counts_down_from_the_last_scan() {
        assertEquals(3, Cockpit.nextScanMinutes(lastScanAt = 0, intervalMin = 10, now = 7 * 60_000L))
        assertEquals(0, Cockpit.nextScanMinutes(lastScanAt = 0, intervalMin = 10, now = 12 * 60_000L))
        assertNull(Cockpit.nextScanMinutes(lastScanAt = null, intervalMin = 10, now = 0))
    }
}
