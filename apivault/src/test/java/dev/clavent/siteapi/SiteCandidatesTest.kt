package dev.clavent.siteapi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteCandidatesTest {
    private fun resource(name: String): String = checkNotNull(javaClass.classLoader.getResource("siteapi/$name")) { "missing fixture $name" }.readText()

    private val api = "https://api.example-sports.test/v1/fixtures?league=tr1"

    @Test fun `a JSON answer yields one candidate per array of rows, with its row path and observed leaves`() {
        val found = SiteCandidates.fromNetworkJson(api, resource("fikstur-api.json"))
        assertEquals(1, found.size)
        val c = found.single()
        assertEquals("data.matches", c.rowsPath)
        assertEquals(3, c.rowCount)
        assertTrue(c.savable)
        assertEquals(CandidateKind.NETWORK, c.kind)
        val leaves = c.leaves.associateBy { it.path }
        assertEquals(FieldType.TEXT, leaves.getValue("home.name").type)
        assertEquals(FieldType.NUMBER, leaves.getValue("score.home").type)
        assertEquals(FieldType.DATE, leaves.getValue("date").type)
        assertEquals("2", leaves.getValue("score.home").sample)
    }

    @Test fun `a fund answer keeps its rows under fund rows with dates and prices`() {
        val found = SiteCandidates.fromNetworkJson("https://api.example-sports.test/fon", resource("fon-api.json"))
        assertEquals("fund.rows", found.single().rowsPath)
        assertEquals(3, found.single().rowCount)
        assertEquals(FieldType.NUMBER, found.single().leaves.single { it.path == "price" }.type)
    }

    @Test fun `text that is not JSON yields no network candidates`() {
        assertTrue(SiteCandidates.fromNetworkJson(api, "<html>not json</html>").isEmpty())
        assertTrue(SiteCandidates.fromNetworkJson(api, "{\"a\":1}").isEmpty())
    }

    @Test fun `rows inside groups are one candidate, and a two element list gives its fields`() {
        val body =
            """{"leagues":[{"name":"A","matches":[{"teams":[{"n":"X"},{"n":"Y"}],"at":"2026-12-23T17:00:00Z"}]},
               {"name":"B","matches":[{"teams":[{"n":"Z"},{"n":"Q"}],"at":"2026-12-23T18:00:00Z"}]}]}"""
        val matches = SiteCandidates.fromNetworkJson(api, body).single { it.rowsPath == "leagues[*].matches" }
        assertEquals(2, matches.rowCount)
        val leaves = matches.leaves.associateBy { it.path }
        assertEquals("Y", leaves.getValue("teams[1].n").sample)
        assertEquals(FieldType.DATE, leaves.getValue("at").type)
    }

    @Test fun `the data of the page is read first and visitor counters, scripts and pictures never`() {
        val page = "https://www.example-sports.test/fikstur"
        val wanted = "https://api.example-sports.test/v1/fixtures"
        val urls =
            listOf(
                "https://www.google-analytics.com/collect?v=1",
                "https://cdn.other.test/app.js",
                "https://cdn.other.test/logo.png",
                "https://ads.other.test/api/list",
                "https://api.example-sports.test/v1/weather",
                wanted,
                page,
                "https://api.example-sports.test/v1/private?token=abc",
            )
        val picked = SiteAddresses.pick(urls, page, "fixtures")
        assertEquals(listOf(wanted, "https://api.example-sports.test/v1/weather", "https://ads.other.test/api/list"), picked)
        assertTrue(SiteAddresses.pick((1..30).map { "https://api.example-sports.test/v$it" }, page, "x").size <= SiteAddresses.MAX_READ)
    }

    @Test fun `embedded script JSON is found under the id of its script`() {
        val found = SiteEmbedded.candidates("https://example-sports.test/fikstur", resource("fikstur-page.html"))
        assertEquals(1, found.size)
        val c = found.single()
        assertEquals(CandidateKind.EMBEDDED, c.kind)
        assertEquals("props.pageProps.matches", c.rowsPath)
        assertEquals(2, c.rowCount)
        assertTrue(c.savable)
        assertEquals("script:__NEXT_DATA__", c.part)
    }

    @Test fun `plain tables become rows under their header names`() {
        val standings = SiteTables.parse(resource("fikstur-page.html"))
        assertEquals(listOf("Takım", "Puan"), standings.single().headers)
        assertEquals(2, standings.single().rowCount)
        val fund = SiteTables.parse(resource("fon-page.html"))
        assertEquals(listOf("Tarih", "Fiyat"), fund.single().headers)
        assertEquals(3, fund.single().rowCount)
        val found = SiteTables.candidates("https://example-sports.test/fon", resource("fon-page.html")).single()
        assertEquals("table:1", found.part)
        assertEquals(mapOf("tarih" to FieldType.DATE, "fiyat" to FieldType.NUMBER), found.leaves.associate { it.path to it.type })
    }

    @Test fun `ranking puts the candidate whose address and fields match the wanted words first`() {
        val fixtures = SiteCandidates.fromNetworkJson(api, resource("fikstur-api.json"))
        val fund = SiteCandidates.fromNetworkJson("https://api.example-sports.test/v1/funds?x=1", resource("fon-api.json"))
        val ranked = SiteRanking.rank(fund + fixtures, wanted = "fikstür fixtures maç")
        assertEquals(api, ranked.first().url)
        assertTrue(SiteRanking.tokens("Fikstür, MAÇ ve fon").containsAll(listOf("fikstur", "mac", "fon")))
    }

    @Test fun `ranking keeps one entry per address and path and limits the list`() {
        val one = SiteCandidates.fromNetworkJson(api, resource("fikstur-api.json"))
        val many = (1..10).flatMap { SiteCandidates.fromNetworkJson("https://api.example-sports.test/v$it", resource("fikstur-api.json")) }
        assertEquals(1, SiteRanking.rank(one + one, wanted = "x").size)
        assertTrue(SiteRanking.rank(many, wanted = "fixtures").size <= SiteRanking.MAX_LISTED)
    }
}
