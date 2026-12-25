package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** H1: key status per environment, and the warning when Binance rejects the key (e.g. the IP changed). */
class KeyStatusTest {
    private class Recorder(
        vararg responses: HttpResponse,
    ) : Http {
        private val queue = responses.toMutableList()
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
            return queue.removeAt(0)
        }
    }

    private val real = "https://fapi.binance.com"
    private val demo = "https://demo-fapi.binance.com"
    private val active = "active-key" to "active-secret"
    private val other = "real-key" to "real-secret"

    private fun client(
        http: Http,
        health: KeyHealth? = null,
        onAlert: (KeyAlert) -> Unit = {},
    ) = BinanceFutures(http, { demo }, { active }, { 1_000L }, health = health, onKeyAlert = onAlert)

    @Test fun realStatusUsesTheGivenKeyAndReadsIpRestriction() {
        val http = Recorder(HttpResponse(200, """{"enableWithdrawals":false,"enableFutures":true,"ipRestrict":true}"""))
        val status = client(http).keyStatus(real, other)
        assertEquals(KeyStatus(KeyCheck.Ok, ipRestricted = true), status)
        assertTrue(http.urls.single().startsWith("https://api.binance.com/sapi/v1/account/apiRestrictions"))
        assertEquals("real-key", http.keys.single())
    }

    /** Binance's documented apiRestrictions response (wallet REST API, Get API Key Permission). */
    @Test fun binancesDocumentedResponseIsRead() {
        val body =
            """{"ipRestrict":true,"createTime":1623840271000,"enableReading":true,"enableWithdrawals":false,""" +
                """"enableInternalTransfer":true,"enableMargin":false,"enableFutures":true,"permitsUniversalTransfer":true,""" +
                """"enableVanillaOptions":false,"enableFixApiTrade":false,"enableFixReadOnly":true,""" +
                """"enableSpotAndMarginTrading":false,"enablePortfolioMarginTrading":true}"""
        assertEquals(KeyStatus(KeyCheck.Ok, ipRestricted = true), client(Recorder(HttpResponse(200, body))).keyStatus(real, other))
    }

    @Test fun realStatusWithoutIpFieldIsNotRestricted() {
        val http = Recorder(HttpResponse(200, """{"enableWithdrawals":false,"enableFutures":false}"""))
        assertEquals(KeyStatus(KeyCheck.FuturesDisabled, false), client(http).keyStatus(real, other))
    }

    @Test fun rejectedRealKeyIsInvalid() {
        val http = Recorder(HttpResponse(401, """{"code":-2015,"msg":"Invalid API-key, IP, or permissions for action."}"""))
        assertEquals(KeyStatus(KeyCheck.Invalid, rejectCode = -2015), client(http).keyStatus(real, other))
    }

    @Test fun badSignatureKeepsBinancesCodeOnBothEnvironments() {
        val body = """{"code":-1022,"msg":"Signature for this request is not valid."}"""
        assertEquals(KeyStatus(KeyCheck.Invalid, rejectCode = -1022), client(Recorder(HttpResponse(400, body))).keyStatus(real, other))
        assertEquals(KeyStatus(KeyCheck.Invalid, rejectCode = -1022), client(Recorder(HttpResponse(400, body))).keyStatus(demo, active))
    }

    @Test fun missingKeyIsInvalidWithoutARequest() {
        val http = Recorder()
        assertEquals(KeyStatus(KeyCheck.Invalid), client(http).keyStatus(real, null))
        assertTrue(http.urls.isEmpty())
    }

    @Test fun demoStatusMakesASignedFuturesCall() {
        val ok = Recorder(HttpResponse(200, "[]"))
        assertEquals(KeyStatus(KeyCheck.Ok), client(ok).keyStatus(demo, active))
        assertTrue(ok.urls.single().startsWith("https://demo-fapi.binance.com/fapi/v2/balance"))
        val bad = Recorder(HttpResponse(401, """{"code":-2015,"msg":"Invalid API-key"}"""))
        assertEquals(KeyStatus(KeyCheck.Invalid, rejectCode = -2015), client(bad).keyStatus(demo, active))
    }

    @Test fun checkKeyForTheGateIsUnchangedByIpRestriction() {
        val http = Recorder(HttpResponse(200, """{"enableWithdrawals":false,"enableFutures":true,"ipRestrict":true}"""))
        val c = BinanceFutures(http, { real }, { active }, { 1_000L })
        assertEquals(KeyCheck.Ok, c.checkKey())
    }

    @Test fun firstRejectionRaisesOneAlertAndSuccessClearsIt() {
        var network = "wifi-1"
        val health = KeyHealth { network }
        val alerts = mutableListOf<KeyAlert>()
        val rejected = HttpResponse(401, """{"code":-2015,"msg":"Invalid API-key, IP, or permissions for action."}""")
        val http =
            Recorder(
                HttpResponse(200, """{"totalMarginBalance":"1","totalWalletBalance":"1","availableBalance":"1","totalUnrealizedProfit":"0"}"""),
                rejected,
                rejected,
                HttpResponse(200, "[]"),
                rejected,
            )
        val c = client(http, health) { alerts += it }
        runCatching { c.account() }
        network = "mobile-7"
        assertThrows(BinanceError.Rejected::class.java) { c.account() }
        assertThrows(BinanceError.Rejected::class.java) { c.account() }
        assertEquals(listOf(KeyAlert(networkChanged = true)), alerts)
        assertEquals(KeyAlert(networkChanged = true), health.alert.value)
        c.keyStatus(demo, active)
        assertNull(health.alert.value)
        assertThrows(BinanceError.Rejected::class.java) { c.account() }
        assertEquals(2, alerts.size)
        assertEquals(KeyAlert(networkChanged = false), alerts.last())
    }

    @Test fun rejectionWithoutAKnownGoodNetworkIsNotCalledANetworkChange() {
        val health = KeyHealth { "wifi-1" }
        assertEquals(KeyAlert(networkChanged = false), health.rejected())
        assertNull(health.rejected())
    }

    @Test fun theAddressBinanceSawComesWithTheAlert() {
        val health = KeyHealth { "wifi-1" }
        val alerts = mutableListOf<KeyAlert>()
        fun refused(ip: String) =
            HttpResponse(401, """{"code":-2015,"msg":"Invalid API-key, IP, or permissions for action, request ip: $ip"}""")
        val http = Recorder(refused("203.0.113.7"), refused("203.0.113.7"), refused("203.0.113.9"))
        val c = client(http, health) { alerts += it }
        repeat(3) { runCatching { c.account() } }
        // The same address is told once; another address is news, because the list needs that one.
        assertEquals(listOf("203.0.113.7", "203.0.113.9"), alerts.map { it.ip })
        assertEquals("203.0.113.9", health.alert.value?.ip)
    }

    @Test fun onlyAnAddressIsReadFromTheMessage() {
        assertEquals("203.0.113.7", KeyHealth.requestIp("Invalid API-key, request ip: 203.0.113.7."))
        assertEquals("2001:db8::1", KeyHealth.requestIp("request ip: 2001:db8::1"))
        assertNull(KeyHealth.requestIp("Invalid API-key, IP, or permissions for action."))
        assertNull(KeyHealth.requestIp("request ip: 999.1.1.1"))
        assertNull(KeyHealth.requestIp("request ip: bad"))
    }

    @Test fun publicRequestRejectionDoesNotRaiseTheKeyAlert() {
        val health = KeyHealth { "wifi-1" }
        val http = Recorder(HttpResponse(400, """{"code":-2015,"msg":"x"}"""))
        assertThrows(BinanceError.Rejected::class.java) { client(http, health).klines("BTCUSDT", Timeframe.H1, 1) }
        assertNull(health.alert.value)
    }

    @Test fun otherRejectionCodesDoNotRaiseTheKeyAlert() {
        val health = KeyHealth { "wifi-1" }
        val http = Recorder(HttpResponse(400, """{"code":-2019,"msg":"Margin is insufficient."}"""))
        assertThrows(BinanceError.Rejected::class.java) { client(http, health).account() }
        assertNull(health.alert.value)
    }

    @Test fun snapshotClientsReportToTheSameHealth() =
        kotlinx.coroutines.runBlocking {
            val health = KeyHealth { "wifi-1" }
            val http = Recorder(HttpResponse(401, """{"code":-2015,"msg":"x"}"""))
            client(http, health).withSnapshot { scoped, _ -> runCatching { scoped.account() } }
            assertNotNull(health.alert.value)
            assertFalse(health.alert.value!!.networkChanged)
        }
}
