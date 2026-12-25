package dev.clavent.siteapi

import dev.clavent.apivault.HostResolver
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException

class SiteFetcherTest {
    /** Scripted transport: answers by exact URL, records every request it actually received. */
    private class ScriptedTransport(val answers: MutableMap<String, SiteReply>) : SiteTransport {
        val seen = mutableListOf<Pair<String, Map<String, String>>>()

        override fun get(
            url: String,
            headers: Map<String, String>,
        ): SiteReply {
            seen += url to headers
            return answers[url] ?: SiteReply(404, null, "text/plain", "")
        }
    }

    private class Clock(var now: Long = 1_000_000L)

    private val api = "https://api.example-sports.test/v1/fixtures?league=tr1"
    private val robotsUrl = "https://api.example-sports.test/robots.txt"
    private val okBody = """{"data":{"matches":[]}}"""

    private fun resolver(map: Map<String, List<InetAddress>> = emptyMap()) =
        HostResolver { host ->
            map[host] ?: listOf(InetAddress.getByAddress(host, byteArrayOf(93.toByte(), 184.toByte(), 216.toByte(), 34.toByte())))
        }

    private fun fetcher(
        transport: SiteTransport,
        clock: Clock,
        dns: Map<String, List<InetAddress>> = emptyMap(),
        audit: MutableList<String> = mutableListOf(),
    ) = SiteFetcher(transport, resolver(dns), clock::now, { audit += it }) { clock.now += it }

    private fun SiteFetcher.read(url: String) = runBlocking { fetch(url) }

    private fun transportWith(vararg answers: Pair<String, SiteReply>) = ScriptedTransport(mutableMapOf(*answers.map { it.first to it.second }.toTypedArray()))

    private val allowAll = robotsUrl to SiteReply(200, null, "text/plain", "User-agent: *\nAllow: /\n")

    @Test fun `a public answer is returned with no cookie or authorization header`() {
        val transport = transportWith(allowAll, api to SiteReply(200, null, "application/json", okBody))
        val result = fetcher(transport, Clock()).read(api)
        assertTrue(result is FetchResult.Answer)
        assertEquals(200, (result as FetchResult.Answer).status)
        val headers = transport.seen.single { it.first == api }.second
        assertTrue(headers.keys.none { it.equals("cookie", true) || it.equals("authorization", true) })
    }

    @Test fun `a secret looking address is refused before anything is sent`() {
        val transport = transportWith(allowAll)
        val result = fetcher(transport, Clock()).read("https://api.example-sports.test/v1?token=abc")
        assertTrue(result is FetchResult.Refused)
        assertTrue(transport.seen.isEmpty())
    }

    @Test fun `a host that resolves to a private address is refused`() {
        val transport = transportWith(allowAll, api to SiteReply(200, null, "application/json", okBody))
        val private = mapOf("api.example-sports.test" to listOf(InetAddress.getByAddress(byteArrayOf(10, 0, 0, 5))))
        val result = fetcher(transport, Clock(), dns = private).read(api)
        assertTrue(result is FetchResult.Refused)
        assertTrue(transport.seen.none { it.first == api })
    }

    @Test fun `a disallowed path is refused and the page is not requested`() {
        val transport =
            transportWith(
                robotsUrl to SiteReply(200, null, "text/plain", "User-agent: *\nDisallow: /v1\n"),
                api to SiteReply(200, null, "application/json", okBody),
            )
        val result = fetcher(transport, Clock()).read(api)
        assertTrue(result is FetchResult.Refused)
        assertTrue((result as FetchResult.Refused).reason.contains("robots"))
        assertTrue(transport.seen.none { it.first == api })
    }

    @Test fun `no robots file means allowed, but an unreadable robots file refuses`() {
        val missing = transportWith(api to SiteReply(200, null, "application/json", okBody))
        assertTrue(fetcher(missing, Clock()).read(api) is FetchResult.Answer)
        val closed = transportWith(robotsUrl to SiteReply(403, null, "text/plain", ""), api to SiteReply(200, null, "application/json", okBody))
        assertTrue(fetcher(closed, Clock()).read(api) is FetchResult.Refused)
    }

    @Test fun `trouble with robots or the name is trouble, never a refusal`() {
        val down = transportWith(robotsUrl to SiteReply(503, null, "text/plain", ""), api to SiteReply(200, null, "application/json", okBody))
        assertTrue(fetcher(down, Clock()).read(api) is FetchResult.Unavailable)
        assertEquals("nothing was sent past robots.txt", listOf(robotsUrl), down.seen.map { it.first })
        val offline = SiteFetcher(down, { throw UnknownHostException(it) }, Clock()::now)
        assertTrue(offline.read(api) is FetchResult.Unavailable)
    }

    @Test fun `robots of a host that forwards to www is read there`() {
        val www = "https://www.example-sports.test/robots.txt"
        val transport =
            transportWith(
                robotsUrl to SiteReply(301, www, "text/plain", ""),
                www to SiteReply(200, null, "text/plain", "User-agent: *\nDisallow: /v1\n"),
                api to SiteReply(200, null, "application/json", okBody),
            )
        assertTrue(fetcher(transport, Clock()).read(api) is FetchResult.Refused)
    }

    @Test fun `a redirect to another public https host is followed and its robots file is checked`() {
        val other = "https://data.example-sports.test/fixtures.json"
        val transport =
            transportWith(
                allowAll,
                api to SiteReply(302, other, "text/plain", ""),
                "https://data.example-sports.test/robots.txt" to SiteReply(200, null, "text/plain", "User-agent: *\nDisallow: /\n"),
                other to SiteReply(200, null, "application/json", okBody),
            )
        val result = fetcher(transport, Clock()).read(api)
        assertTrue("was $result", result is FetchResult.Refused)
        assertTrue(transport.seen.none { it.first == other })
    }

    @Test fun `a redirect to plain http, a private address or a loop is refused`() {
        val plain = transportWith(allowAll, api to SiteReply(301, "http://api.example-sports.test/x", "text/plain", ""))
        assertTrue(fetcher(plain, Clock()).read(api) is FetchResult.Refused)
        val local = transportWith(allowAll, api to SiteReply(301, "https://127.0.0.1/x", "text/plain", ""))
        assertTrue(fetcher(local, Clock()).read(api) is FetchResult.Refused)
        val loop = transportWith(allowAll, api to SiteReply(301, api, "text/plain", ""))
        assertTrue(fetcher(loop, Clock()).read(api) is FetchResult.Unavailable)
    }

    @Test fun `a second call waits for its turn and a site that asks for longer pauses gets them`() {
        val clock = Clock()
        val transport = transportWith(allowAll, api to SiteReply(200, null, "application/json", okBody))
        val f = fetcher(transport, clock)
        val start = clock.now
        repeat(2) { assertTrue(f.read(api) is FetchResult.Answer) }
        assertEquals(SitePacer.CALL_GAP_MS, clock.now - start)

        val slow = transportWith(robotsUrl to SiteReply(200, null, "text/plain", "User-agent: *\nCrawl-delay: 30\n"), api to SiteReply(200, null, "application/json", okBody))
        val patient = fetcher(slow, clock)
        assertTrue(patient.read(api) is FetchResult.Answer)
        assertEquals(30_000L, (patient.read(api) as FetchResult.TooSoon).retryAfterMs)
        assertEquals(1, slow.seen.count { it.first == api })
    }

    @Test fun `the answer is read in the letters it names`() {
        assertEquals("windows-1254", HttpUrlSiteTransport.charsetOf("text/html; charset=windows-1254").name())
        assertEquals(Charsets.UTF_8, HttpUrlSiteTransport.charsetOf("application/json"))
        assertEquals(Charsets.UTF_8, HttpUrlSiteTransport.charsetOf("text/html; charset=yok-boyle"))
    }

    @Test fun `status codes are reported, rate limits and server errors are unavailable`() {
        val clock = Clock()
        val transport = transportWith(allowAll, api to SiteReply(404, null, "text/plain", ""))
        val f = fetcher(transport, clock)
        assertEquals(404, (f.read(api) as FetchResult.Answer).status)
        clock.now += 61_000
        transport.answers[api] = SiteReply(429, null, "text/plain", "", retryAfterSeconds = 120)
        val limited = f.read(api)
        assertEquals(120_000L, (limited as FetchResult.Answer).retryAfterMs)
        assertEquals("quiet for as long as it asked", 120_000L, (f.read(api) as FetchResult.TooSoon).retryAfterMs)
        clock.now += 121_000
        transport.answers[api] = SiteReply(503, null, "text/plain", "")
        assertTrue(f.read(api) is FetchResult.Unavailable)
    }

    @Test fun `an answer over the size limit is refused, not cut and served`() {
        val transport = transportWith(allowAll, api to SiteReply(200, null, "application/json", okBody, tooLarge = true))
        assertTrue(fetcher(transport, Clock()).read(api) is FetchResult.Refused)
    }

    @Test fun `each request is audited with host and status only`() {
        val audit = mutableListOf<String>()
        val transport = transportWith(allowAll, api to SiteReply(200, null, "application/json", okBody))
        fetcher(transport, Clock(), audit = audit).read(api)
        assertEquals(listOf("site_api host=api.example-sports.test status=200"), audit)
    }
}
