package dev.clavent.futures

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class AccountSyncExitReasonTest {
    private val now = 1_700_000_000_000L
    private val openedAt = now - 60_000L
    private val closedAt = now - 1_000L

    private class FakeHttp(
        vararg responses: HttpResponse,
    ) : Http {
        private val queue = responses.toMutableList()

        override fun request(
            method: String,
            url: String,
            headers: Map<String, String>,
            body: String?,
        ): HttpResponse = queue.removeAt(0)
    }

    @Test fun `reconciliation records TP when realized PnL implies the take profit price`() =
        runBlocking {
            // Sync request order: account, position mode, positions (empty: already closed
            // on the exchange), open orders, algo orders, then REALIZED_PNL, COMMISSION and FUNDING_FEE
            // income pages. A +10.0 realized PnL on a 1.0-qty long entered at 100 implies
            // an exit at 110.0, exactly the take-profit price.
            val http =
                FakeHttp(
                    HttpResponse(
                        200,
                        """{"totalMarginBalance":"1010","totalWalletBalance":"1010",""" +
                            """"availableBalance":"1010","totalUnrealizedProfit":"0"}""",
                    ),
                    HttpResponse(200, """{"dualSidePosition":false}"""),
                    HttpResponse(200, """[]"""),
                    HttpResponse(200, """[]"""),
                    HttpResponse(200, """[]"""),
                    HttpResponse(
                        200,
                        """[{"symbol":"BTCUSDT","income":"10","time":$closedAt,""" +
                            """"incomeType":"REALIZED_PNL","tranId":1}]""",
                    ),
                    HttpResponse(200, """[{"symbol":"BTCUSDT","income":"-0.1","time":$openedAt,"incomeType":"COMMISSION","tranId":1}]"""),
                    HttpResponse(200, """[{"symbol":"BTCUSDT","income":"-0.5","time":$closedAt,"incomeType":"FUNDING_FEE","tranId":1}]"""),
                )
            val client =
                BinanceFutures(
                    http,
                    { "https://testnet.binancefuture.com" },
                    { "api-key" to "super-secret" },
                    { now },
                )
            val store = InMemoryFuturesStore()
            store.savePosition(
                Position(
                    id = "p1",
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
                    stopKnown = true,
                    tpKnown = true,
                    originalQty = 1.0,
                    initialRisk = 5.0,
                    contextId = client.contextId(),
                ),
            )

            AccountSync(client, store, clock = { now }).sync(client)

            val closed = store.positions(Kind.REAL).single()
            assertNotNull(closed.closedAt)
            assertEquals(110.0, closed.exit ?: Double.NaN, 1e-9)
            assertEquals(9.4, closed.pnl ?: Double.NaN, 1e-9)
            assertEquals(-0.5, closed.fundingNet, 1e-9)
            assertEquals(-0.1, closed.commissionNet, 1e-9)
            assertEquals(ExitReason.TP, closed.exitReason)
        }
}
