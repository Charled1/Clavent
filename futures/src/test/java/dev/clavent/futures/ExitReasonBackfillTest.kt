package dev.clavent.futures

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExitReasonBackfillTest {
    private val now = 1_700_000_000_000L
    private val openedAt = now - 60_000L
    private val closedAt = now - 1_000L

    private fun closedReal(id: String = "p1") =
        Position(
            id = id,
            kind = Kind.REAL,
            proposalId = null,
            symbol = "BTCUSDT",
            side = Side.LONG,
            entry = 100.0,
            qty = 1.0,
            stop = 95.0,
            tp = 110.0,
            openedAt = openedAt,
            lastCandleTime = openedAt,
            closedAt = closedAt,
            exit = 110.0,
            exitReason = ExitReason.MANUAL,
            pnl = 1.0,
            stopKnown = true,
            tpKnown = true,
            originalQty = 1.0,
            contextId = "ctx",
        )

    private fun exchangeCloseJournal(
        store: InMemoryFuturesStore,
        position: Position,
    ) {
        store.appendJournal(
            JournalLine(
                id = "close-${position.id}-1",
                at = closedAt,
                event = JournalEvent.CLOSE,
                kind = Kind.REAL,
                text = "exchange position closed",
                positionId = position.id,
                symbol = position.symbol,
                contextId = "ctx",
            ),
        )
    }

    private fun realCloseJournal(
        store: InMemoryFuturesStore,
        position: Position,
    ) {
        store.appendJournal(
            JournalLine(
                id = "close-${position.id}-1",
                at = closedAt,
                event = JournalEvent.CLOSE,
                kind = Kind.REAL,
                text = "real close",
                positionId = position.id,
                symbol = position.symbol,
                contextId = "ctx",
            ),
        )
    }

    @Test fun `backfill re-labels the reported XRP short stopped on the exchange`() {
        val store = InMemoryFuturesStore()
        val xrp =
            closedReal("xrp").copy(
                symbol = "XRPUSDT",
                side = Side.SHORT,
                entry = 0.7825,
                stop = 0.81,
                tp = 0.735,
                exit = 0.8112,
            )
        store.savePosition(xrp)
        exchangeCloseJournal(store, xrp)

        assertEquals(1, backfillExchangeExitReasons(store) { now })

        assertEquals(ExitReason.STOP, store.positions(Kind.REAL).single().exitReason)
    }

    @Test fun `backfill re-labels a take-profit close`() {
        val store = InMemoryFuturesStore()
        val position = closedReal()
        store.savePosition(position)
        exchangeCloseJournal(store, position)

        assertEquals(1, backfillExchangeExitReasons(store) { now })

        assertEquals(ExitReason.TP, store.positions(Kind.REAL).single().exitReason)
    }

    @Test fun `backfill leaves a mid-price manual close MANUAL and does not count it`() {
        val store = InMemoryFuturesStore()
        val position = closedReal().copy(exit = 102.0)
        store.savePosition(position)
        exchangeCloseJournal(store, position)

        assertEquals(0, backfillExchangeExitReasons(store) { now })

        assertEquals(ExitReason.MANUAL, store.positions(Kind.REAL).single().exitReason)
    }

    @Test fun `backfill never touches paper experiment or shadow closes`() {
        val store = InMemoryFuturesStore()
        val kinds = listOf(Kind.PAPER, Kind.EXPERIMENT, Kind.SHADOW)
        kinds.forEachIndexed { index, kind ->
            val position = closedReal("v$index").copy(kind = kind)
            store.savePosition(position)
            exchangeCloseJournal(store, position)
        }

        assertEquals(0, backfillExchangeExitReasons(store) { now })

        assertTrue(store.positions().all { it.exitReason == ExitReason.MANUAL })
    }

    @Test fun `backfill runs only once`() {
        val store = InMemoryFuturesStore()
        val position = closedReal()
        store.savePosition(position)
        exchangeCloseJournal(store, position)
        assertEquals(1, backfillExchangeExitReasons(store) { now })

        val late = closedReal("late").copy(exit = 94.0)
        store.savePosition(late)
        exchangeCloseJournal(store, late)

        assertEquals(0, backfillExchangeExitReasons(store) { now })
        val byId = store.positions(Kind.REAL).associateBy { it.id }
        assertEquals(ExitReason.TP, byId.getValue("p1").exitReason)
        assertEquals(ExitReason.MANUAL, byId.getValue("late").exitReason)
        assertEquals(
            1,
            store.journal(Int.MAX_VALUE).count { it.text.startsWith(EXIT_REASON_CORRECTION_TEXT) },
        )
    }

    @Test fun `app-sent closes stay MANUAL`() {
        val store = InMemoryFuturesStore()
        val userClosed = closedReal("user")
        store.savePosition(userClosed)
        realCloseJournal(store, userClosed)
        val partiallyClosed = closedReal("partial").copy(localCloseVersion = 1)
        store.savePosition(partiallyClosed)
        exchangeCloseJournal(store, partiallyClosed)
        val versioned = closedReal("versioned").copy(localCloseVersion = 1)
        store.savePosition(versioned)

        assertEquals(0, backfillExchangeExitReasons(store) { now })

        assertTrue(store.positions(Kind.REAL).all { it.exitReason == ExitReason.MANUAL })
    }

    @Test fun `backfilled position is noted again and its stale lesson is dropped`() {
        val store = InMemoryFuturesStore()
        val position = closedReal()
        store.savePosition(position)
        exchangeCloseJournal(store, position)
        store.appendJournal(
            JournalLine(
                id = "note-p1-1",
                at = closedAt + 1L,
                event = JournalEvent.NOTE,
                kind = Kind.REAL,
                text = "position noted",
                positionId = position.id,
                symbol = position.symbol,
                contextId = "ctx",
            ),
        )
        store.saveLesson(
            Lesson(
                id = "lesson-1",
                tradeId = position.id,
                kind = Kind.REAL,
                symbol = position.symbol,
                setup = "",
                text = "closed manually",
                why = "",
                tags = emptyList(),
                createdAt = closedAt + 2L,
                marketNote = "note",
                contextId = "ctx",
            ),
        )
        assertTrue(store.noteNeeded().isEmpty())

        assertEquals(1, backfillExchangeExitReasons(store) { now })

        assertEquals(ExitReason.TP, store.positions(Kind.REAL).single().exitReason)
        assertEquals(listOf("p1"), store.noteNeeded().map { it.id })
        assertTrue(store.lessons().isEmpty())
        assertTrue(
            store.journal(Int.MAX_VALUE).any {
                it.text.startsWith(EXIT_REASON_CORRECTION_TEXT) && it.positionId == "p1"
            },
        )
    }

    @Test fun `first account sync after the update backfills`() =
        runBlocking {
            val http =
                object : Http {
                    private val queue =
                        listOf(
                            HttpResponse(
                                200,
                                """{"totalMarginBalance":"1010","totalWalletBalance":"1010",""" +
                                    """"availableBalance":"1010","totalUnrealizedProfit":"0"}""",
                            ),
                            HttpResponse(200, """{"dualSidePosition":false}"""),
                            HttpResponse(200, """[]"""),
                            HttpResponse(200, """[]"""),
                            HttpResponse(200, """[]"""),
                        ).toMutableList()

                    override fun request(
                        method: String,
                        url: String,
                        headers: Map<String, String>,
                        body: String?,
                    ): HttpResponse = queue.removeAt(0)
                }
            val client =
                BinanceFutures(
                    http,
                    { "https://testnet.binancefuture.com" },
                    { "api-key" to "super-secret" },
                    { now },
                )
            val store = InMemoryFuturesStore()
            val xrp =
                closedReal("xrp").copy(
                    symbol = "XRPUSDT",
                    side = Side.SHORT,
                    entry = 0.7825,
                    stop = 0.81,
                    tp = 0.735,
                    exit = 0.8112,
                    contextId = client.contextId(),
                )
            store.savePosition(xrp)
            exchangeCloseJournal(store, xrp)

            AccountSync(client, store, clock = { now }).sync(client)

            assertEquals(ExitReason.STOP, store.positions(Kind.REAL).single().exitReason)
        }

    @Test fun `open real count ignores virtual waiting and closed positions`() {
        val store = InMemoryFuturesStore()

        fun open(
            id: String,
            kind: Kind,
            pendingUntil: Long? = null,
            closed: Boolean = false,
            unfilled: Boolean = false,
        ) = Position(
            id = id,
            kind = kind,
            proposalId = null,
            symbol = "BTCUSDT",
            side = Side.LONG,
            entry = 100.0,
            qty = 1.0,
            stop = 95.0,
            tp = 110.0,
            openedAt = openedAt,
            lastCandleTime = openedAt,
            closedAt = if (closed) closedAt else null,
            pendingUntil = pendingUntil,
            unfilled = unfilled,
            contextId = "ctx",
        )
        store.savePosition(open("real", Kind.REAL))
        store.savePosition(open("paper", Kind.PAPER))
        store.savePosition(open("shadow", Kind.SHADOW, pendingUntil = now + 60_000L))
        store.savePosition(open("experiment", Kind.EXPERIMENT))
        store.savePosition(open("closed", Kind.REAL, closed = true))
        store.savePosition(open("unfilled", Kind.REAL, unfilled = true))

        assertEquals(1, store.positions().countOpenReal())
        assertEquals(1, store.positions(Kind.REAL, true).size)
    }
}
