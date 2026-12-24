package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Futures wallet card: real and demo balances read from Binance, the paper engine's own result. */
class WalletTest {
    private class Recorder(
        private val response: HttpResponse,
    ) : Http {
        val urls = mutableListOf<String>()
        val keys = mutableListOf<String?>()

        override fun request(
            method: String,
            url: String,
            headers: Map<String, String>,
            body: String?,
        ): HttpResponse {
            urls += url
            keys += headers["X-MBX-APIKEY"]
            return response
        }
    }

    private val demo = "https://demo-fapi.binance.com"
    private val real = "https://fapi.binance.com"

    private fun client(http: Http) = BinanceFutures(http, { demo }, { "active-key" to "active-secret" }, { 1_000L })

    @Test fun walletReadsTheGivenEnvironmentsAccountWithItsOwnKey() {
        val http =
            Recorder(
                HttpResponse(
                    200,
                    """{"totalMarginBalance":"105.5","totalWalletBalance":"100","availableBalance":"90.25","totalUnrealizedProfit":"5.5"}""",
                ),
            )
        assertEquals(WalletRead.Ok(FuturesAccount(105.5, 100.0, 90.25, 5.5)), client(http).wallet(real, "real-key" to "real-secret"))
        assertTrue(http.urls.single().startsWith("https://fapi.binance.com/fapi/v2/account"))
        assertEquals("real-key", http.keys.single())
    }

    @Test fun aRefusedWalletKeepsBinancesCode() {
        val http = Recorder(HttpResponse(400, """{"code":-1022,"msg":"Signature for this request is not valid."}"""))
        assertEquals(WalletRead.Refused(-1022), client(http).wallet(demo, "k" to "s"))
    }

    @Test fun noKeyMeansNoRequest() {
        val http = Recorder(HttpResponse(200, "{}"))
        assertEquals(WalletRead.NoKey, client(http).wallet(demo, null))
        assertTrue(http.urls.isEmpty())
    }

    @Test fun aNetworkFailureIsNotARefusal() {
        val http = Recorder(HttpResponse(503, "busy"))
        assertEquals(WalletRead.Failed, client(http).wallet(demo, "k" to "s"))
    }

    private fun position(
        kind: Kind,
        closed: Boolean,
        pnl: Double? = null,
    ) = Position(
        id = "$kind-$closed-$pnl",
        kind = kind,
        proposalId = null,
        symbol = "BTCUSDT",
        side = Side.LONG,
        entry = 100.0,
        qty = 1.0,
        stop = 90.0,
        tp = 120.0,
        openedAt = 0L,
        lastCandleTime = 0L,
        closedAt = if (closed) 10L else null,
        pnl = pnl,
        realizedPnl = pnl ?: 0.0,
    )

    @Test fun theVirtualPortfolioCountsItsOwnTradesOnly() {
        val mine = position(Kind.PAPER, closed = true, pnl = 10.0).copy(portfolio = 7L)
        val open = position(Kind.EXPERIMENT, closed = false).copy(portfolio = 7L, margin = 40.0)
        val old = position(Kind.PAPER, closed = true, pnl = -500.0)
        val real = position(Kind.REAL, closed = true, pnl = -3.0).copy(portfolio = 7L)
        val p = PaperPortfolio.of(listOf(mine, open, old, real), start = 100.0, resetAt = 7L)
        assertEquals(PaperPortfolio(start = 100.0, realized = 10.0, used = 40.0, closed = 1, open = 1), p)
        assertEquals(110.0, p.balance, 1e-9)
        assertEquals(70.0, p.free, 1e-9)
        assertFalse(p.exhausted)
        assertTrue(p.copy(realized = -55.0).exhausted)
    }

    @Test fun pendingOrdersReserveMarginButAreNotOpenPositions() {
        val filled = position(Kind.PAPER, closed = false).copy(portfolio = 7L, margin = 20.0)
        val waiting = filled.copy(id = "waiting", pendingUntil = 10L, margin = 15.0)
        val rows = listOf(filled, waiting, waiting.copy(id = "old", portfolio = 0L))
        val paper = PaperPortfolio.of(rows, start = 100.0, resetAt = 7L)
        assertEquals(1, paper.open)
        assertEquals(1, paper.pending)
        assertEquals(65.0, paper.free, 1e-9)
    }

    @Test fun everyVirtualTradeUsesTheSameShareOfTheLimit() {
        val sizing = PaperPortfolio(1000.0, 0.0, 0.0, 0, 0).sizing(100.0, 98.0, 106.0, RuleSet(leverage = 5), 0.01)
        assertEquals(100.0, sizing.margin, 0.5)
    }
}
