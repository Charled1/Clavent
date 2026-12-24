package dev.clavent.siteapi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteBoundaryTest {
    @Test fun `public https pages are allowed`() {
        assertNull(SiteBoundary.checkPageUrl("https://example-sports.test/fikstur"))
        assertNull(SiteBoundary.checkRequestUrl("https://api.example-sports.test:443/v1/fixtures?league=tr1"))
    }

    @Test fun `only https on the default port is allowed`() {
        assertNotNull(SiteBoundary.checkPageUrl("http://example-sports.test/fikstur"))
        assertNotNull(SiteBoundary.checkPageUrl("https://example-sports.test:8443/fikstur"))
        assertNotNull(SiteBoundary.checkPageUrl("file:///sdcard/a.json"))
        assertNotNull(SiteBoundary.checkPageUrl("javascript:alert(1)"))
        assertNotNull(SiteBoundary.checkPageUrl("//example-sports.test/x"))
    }

    @Test fun `user info, IP literals and localhost are refused`() {
        assertNotNull(SiteBoundary.checkPageUrl("https://user:pw@example-sports.test/x"))
        assertNotNull(SiteBoundary.checkPageUrl("https://127.0.0.1/x"))
        assertNotNull(SiteBoundary.checkPageUrl("https://169.254.169.254/latest"))
        assertNotNull(SiteBoundary.checkPageUrl("https://[::1]/x"))
        assertNotNull(SiteBoundary.checkPageUrl("https://localhost/x"))
    }

    @Test fun `banks and identity sites are refused by host`() {
        assertNotNull(SiteBoundary.checkPageUrl("https://www.akbank.com.tr/fon"))
        assertNotNull(SiteBoundary.checkPageUrl("https://bankfix.test/x"))
        assertNotNull(SiteBoundary.checkPageUrl("https://turkiye.gov.tr/x"))
        assertNotNull(SiteBoundary.checkPageUrl("https://www.turkiye.gov.tr/x"))
        assertNotNull(SiteBoundary.checkPageUrl("https://giris.edevlet.gov.tr/x"))
        listOf("www.garantibbva.com.tr", "papara.com", "www.binance.com", "odeme.example.test").forEach {
            assertNotNull(it, SiteBoundary.checkPageUrl("https://$it/x"))
        }
        // Public price pages are no bank: no sign-in is ever sent and nothing can be bought here.
        listOf("www.tefas.gov.tr", "finans.example.test", "www.borsa.example.test").forEach { assertNull(it, SiteBoundary.checkPageUrl("https://$it/x")) }
    }

    @Test fun `secret looking query names and token like values are refused`() {
        assertNotNull(SiteBoundary.checkRequestUrl("https://api.example-sports.test/v1?token=abc"))
        assertNotNull(SiteBoundary.checkRequestUrl("https://api.example-sports.test/v1?api_key=abc"))
        assertNotNull(SiteBoundary.checkRequestUrl("https://api.example-sports.test/v1?sig=abc"))
        assertNotNull(SiteBoundary.checkRequestUrl("https://api.example-sports.test/v1?x=Z9x2Kq7LmP0aRt5VbN8cYw3H"))
        assertNull(SiteBoundary.checkRequestUrl("https://api.example-sports.test/v1?code=ZQX&day=2026-12-23"))
    }

    @Test fun `secret names are recognised in any spelling`() {
        listOf("token", "Access-Token", "api_key", "APIKEY", "sessionId", "sig", "signature", "auth", "password", "secret", "jwt")
            .forEach { assertTrue(it, SiteBoundary.isSecretName(it)) }
        listOf("code", "day", "league", "signal", "design", "keyword").forEach { assertTrue(it, !SiteBoundary.isSecretName(it)) }
    }

    @Test fun `login forms, captchas and access denials are walls`() {
        assertEquals(true, SiteBoundary.wallReason(200, "<form><input type=\"password\" name=\"p\"></form>", "Giriş").isNotNull())
        assertEquals(true, SiteBoundary.wallReason(200, "<html><title>Just a moment...</title></html>", "Just a moment...").isNotNull())
        assertEquals(true, SiteBoundary.wallReason(200, "<title>Access denied</title>", "Access denied").isNotNull())
        assertEquals(true, SiteBoundary.wallReason(200, "<p>Lütfen insan doğrulaması yapın</p>", "").isNotNull())
        assertEquals(true, SiteBoundary.wallReason(403, "", "").isNotNull())
        assertEquals(true, SiteBoundary.wallReason(401, "", "").isNotNull())
        assertEquals(true, SiteBoundary.wallReason(429, "", "").isNotNull())
        assertNull(SiteBoundary.wallReason(200, "<table><tr><td>Fon</td></tr></table>", "Fonlar"))
    }

    @Test fun `a long page that mentions a captcha in passing is not a wall`() {
        val long = "<p>" + "fon tablosu ".repeat(5000) + "captcha</p>"
        assertNull(SiteBoundary.wallReason(200, long, "Fonlar"))
    }

    @Test fun `a public page with a login box or a captcha script is not a wall, a login page is`() {
        val box = "<input type=\"password\" name=\"p\">"
        val news = "<p>" + "Süper Lig haberleri ".repeat(200) + "</p>"
        assertNull(SiteBoundary.wallReason(200, "$news$box<script src=\"https://cdnjs.cloudflare.com/captcha.js\"></script>", "Fikstür"))
        assertNotNull(SiteBoundary.wallReason(200, news + box, "Üye girişi"))
        assertNotNull(SiteBoundary.wallReason(200, "<script>" + "x".repeat(50_000) + "</script>" + box, "Hoş geldin"))
    }

    private fun Any?.isNotNull() = this != null
}
