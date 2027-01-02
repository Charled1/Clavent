package dev.clavent.siteapi

import dev.clavent.apivault.HostResolver
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.time.ZoneId

/** The facade end to end, on invented pages and a scripted network: nothing real is ever called. */
class SiteApiFlowTest {
    @get:Rule val folder = TemporaryFolder()

    private val page = "https://example-sports.test/fikstur"
    private val observed = "https://api.example-sports.test/v1/fixtures?league=tr1&day=2026-12-23"
    private val moved = "https://api.example-sports.test/v2/matches?league=tr1&day=2026-12-23"
    private val fund = "https://fund.example-sports.test/v1/fon?code=ZQX"
    private val sample = mapOf("league" to "tr1", "day" to "2026-12-23")
    private val hour = 3_600_000L
    private val id = "lig_fikstur"

    private class Clock(var now: Long = 1_750_000_000_000L)

    /** Scripted network: answers by exact URL; a missing answer is a 404, a null answer throws like a dead connection. */
    private class Net {
        val answers = mutableMapOf<String, SiteReply?>()
        val seen = mutableListOf<String>()
        val transport =
            object : SiteTransport {
                override fun get(
                    url: String,
                    headers: Map<String, String>,
                ): SiteReply {
                    seen += url
                    if (url.endsWith("/robots.txt")) {
                        return answers[url] ?: SiteReply(200, null, "text/plain", "User-agent: *\nAllow: /\n")
                    }
                    val reply = if (answers.containsKey(url)) answers[url] else SiteReply(404, null, "text/plain", "")
                    return reply ?: throw IOException("connection reset")
                }
            }
    }

    private class Scripted(var outcome: ProbeOutcome) : PageProbe {
        override suspend fun load(pageUrl: String): ProbeOutcome = outcome
    }

    private fun resource(name: String): String = checkNotNull(javaClass.classLoader.getResource("siteapi/$name")) { "missing fixture $name" }.readText()

    private fun loaded(
        html: String,
        vararg resources: String,
    ) = Scripted(ProbeOutcome.Loaded(PageEvidence(page, 200, "Süper Lig Fikstürü", html, resources.toList())))

    private class Rig(
        val clock: Clock,
        val net: Net,
        val store: SiteRecipeStore,
        val fetcher: SiteFetcher,
        val api: SiteApi,
    ) {
        fun withProbe(probe: PageProbe) = SiteApi(store, fetcher, probe, clock::now, ZoneId.of("Europe/Istanbul"))
    }

    private fun rig(
        probe: PageProbe,
        net: Net = Net(),
        clock: Clock = Clock(),
    ): Rig {
        val store = SiteRecipeStore(folder.newFile("recipes-${System.nanoTime()}.json"))
        val publicHost = HostResolver { host -> listOf(InetAddress.getByAddress(host, byteArrayOf(93, 184.toByte(), 216.toByte(), 34))) }
        val fetcher = SiteFetcher(net.transport, publicHost, clock::now) { clock.now += it }
        val api = SiteApi(store, fetcher, probe, clock::now, ZoneId.of("Europe/Istanbul"))
        return Rig(clock, net, store, fetcher, api)
    }

    private fun recipe(dailyCap: Int = SiteRecipe.DEFAULT_DAILY_CAP) =
        SiteRecipe(
            id = "lig_fikstur",
            name = "Lig fikstürü",
            pageUrl = page,
            request = RecipeRequest("api.example-sports.test", "/v1/fixtures", mapOf("league" to "{league}", "day" to "{day}")),
            params = listOf(RecipeParam("league", ParamType.ENUM, values = listOf("tr1", "tr2")), RecipeParam("day", ParamType.DATE)),
            rowsPath = "data.matches",
            fields =
                listOf(
                    RecipeField("home", "home.name", FieldType.TEXT, FieldCheck(CheckKind.NON_BLANK)),
                    RecipeField("goalsHome", "score.home", FieldType.NUMBER, FieldCheck(CheckKind.RANGE, min = 0.0, max = 30.0)),
                    RecipeField("kickoff", "date", FieldType.DATE, FieldCheck(CheckKind.DATE_ISO)),
                ),
            dailyCap = dailyCap,
        )

    /** A recipe saved from the observed address an hour ago: nothing is fresh any more. */
    @Test fun cacheFollowsSourceAndProjectionAndCanBeTrimmed() {
        val r = savedRig()
        assertTrue(r.call() is CallOutcome.Rows)
        val sent = r.net.seen.size
        assertTrue((r.call() as CallOutcome.Rows).fromCache)
        assertEquals(sent, r.net.seen.size)
        val original = r.saved()
        r.store.put(original.copy(fields = original.fields.take(1), version = original.version + 1))
        r.clock.now += 10000
        val limited = r.call() as CallOutcome.Rows
        assertFalse(limited.fromCache)
        assertEquals(1, limited.rows.first().jsonObject.size)
        assertTrue(r.net.seen.size > sent)
        assertTrue(r.api.releaseRows() > 0)
        assertEquals(0, r.api.releaseRows())
        r.clock.now += 10000
        assertFalse((r.call() as CallOutcome.Rows).fromCache)
        assertFalse((savedRig().call() as CallOutcome.Rows).fromCache)
    }

    private fun savedRig(dailyCap: Int = SiteRecipe.DEFAULT_DAILY_CAP): Rig {
        val r = rig(loaded(resource("fikstur-page.html"), observed, fund))
        r.net.answers[observed] = SiteReply(200, null, "application/json", resource("fikstur-api.json"))
        r.net.answers[fund] = SiteReply(200, null, "application/json", resource("fon-api.json"))
        runBlocking { r.api.find(page, "fikstür fixtures") }
        val outcome = runBlocking { r.api.save(recipe(dailyCap), sample) }
        assertTrue("save: $outcome", outcome is SaveOutcome.Saved)
        r.clock.now += hour
        return r
    }

    private fun Rig.call(values: Map<String, String> = sample) = runBlocking { api.call(id, values) }

    private fun Rig.saved() = store.get(id)!!

    private fun json(name: String) = SiteReply(200, null, "application/json", resource(name))

    @Test fun `find ranks the fixture address first and lists the JSON and the tables inside the page as well`() {
        val r = rig(loaded(resource("fikstur-page.html"), observed, fund))
        r.net.answers[observed] = json("fikstur-api.json")
        r.net.answers[fund] = json("fon-api.json")
        r.net.answers[page] = SiteReply(200, null, "text/html; charset=utf-8", resource("fikstur-page.html"))
        val report = runBlocking { r.api.find(page, "fikstür fixtures") }
        assertNull(report.refusal)
        assertEquals(observed, report.candidates.first().url)
        assertEquals(CandidateKind.NETWORK, report.candidates.first().kind)
        assertTrue(report.candidates.any { it.kind == CandidateKind.EMBEDDED && it.part == "script:__NEXT_DATA__" })
        assertTrue(report.candidates.any { it.kind == CandidateKind.TABLE && it.part == "table:1" })
    }

    @Test fun `a login page is refused and no address on it is requested`() {
        val r = rig(loaded("<form><input type=\"password\" name=\"p\"></form>", observed))
        val report = runBlocking { r.api.find(page, "fikstür") }
        assertTrue(report.refusal!!.contains("login"))
        assertTrue(report.candidates.isEmpty())
        assertTrue(r.net.seen.none { it == observed })
    }

    @Test fun `a bank page is refused before the page is even loaded`() {
        val r = rig(loaded("<p>x</p>"))
        val report = runBlocking { r.api.find("https://www.akbank.com.tr/fon", "fon") }
        assertNotNull(report.refusal)
        assertTrue(r.net.seen.isEmpty())
    }

    @Test fun `save needs an address that find has seen and keeps only the definition of the agent`() {
        val r = rig(loaded(resource("fikstur-page.html"), observed))
        r.net.answers[observed] = json("fikstur-api.json")
        val before = runBlocking { r.api.save(recipe(), sample) }
        assertTrue("no find yet: $before", before is SaveOutcome.Invalid)
        runBlocking { r.api.find(page, "fikstür") }
        val forged = RecipeSnapshot(9, RecipeRequest("evil.test", "/x"), emptyList(), emptyMap(), "", emptyList(), emptyList(), 0L)
        val saved = runBlocking { r.api.save(recipe().copy(previous = forged, version = 7, status = RecipeStatus.BROKEN), sample) }
        assertTrue("$saved", saved is SaveOutcome.Saved)
        val stored = r.saved()
        assertEquals(RecipeStatus.OK, stored.status)
        assertEquals(1, stored.version)
        assertNull(stored.previous)
        assertEquals(3.0, stored.shape.single { it.name == "goalsHome" }.max!!, 1e-9)
        val again = runBlocking { r.api.save(recipe().copy(name = "Yeni"), sample) }
        assertTrue("$again", again is SaveOutcome.Saved)
        assertEquals("the same id is its next version", 2, r.saved().version)
        assertEquals(1, r.saved().previous!!.version)
    }

    @Test fun `a sample call that fails or has no rows leaves nothing saved`() {
        val r = rig(loaded(resource("fikstur-page.html"), observed))
        r.net.answers[observed] = json("fikstur-api.json")
        runBlocking { r.api.find(page, "fikstür") }
        for (body in listOf("<html>not json</html>", """{"data":{"matches":[]}}""")) {
            r.net.answers[observed] = SiteReply(200, null, "application/json", body)
            val outcome = runBlocking { r.api.save(recipe(), sample) }
            assertTrue("$outcome", outcome is SaveOutcome.Invalid)
        }
        assertNull(r.store.get(id))
    }

    @Test fun `a page on the same host as its data is found, saved and called in one go`() {
        val own = "https://example-sports.test/api/fixtures?league=tr1&day=2026-12-23"
        val r = rig(loaded(resource("fikstur-page.html"), own))
        r.net.answers[own] = json("fikstur-api.json")
        assertEquals(own, runBlocking { r.api.find(page, "fixtures") }.candidates.first().url)
        val definition = recipe().let { it.copy(request = it.request.copy(host = "example-sports.test", path = "/api/fixtures")) }
        val saved = runBlocking { r.api.save(definition, sample) }
        assertTrue("$saved", saved is SaveOutcome.Saved)
        assertTrue(r.call() is CallOutcome.Rows)
    }

    @Test fun `a plain table inside a page can be a recipe too`() {
        val prices = "https://example-sports.test/fon?code=ZQX"
        val r = rig(Scripted(ProbeOutcome.Loaded(PageEvidence(prices, 200, "Fon", resource("fon-page.html"), emptyList()))))
        r.net.answers[prices] = SiteReply(200, null, "text/html", resource("fon-page.html"))
        assertEquals("table:1", runBlocking { r.api.find(prices, "fon fiyat") }.candidates.first().part)
        val table =
            SiteRecipe(
                id = "fon_fiyat",
                name = "Fon fiyatı",
                pageUrl = prices,
                request = RecipeRequest("example-sports.test", "/fon", mapOf("code" to "{code}"), part = "table:1"),
                params = listOf(RecipeParam("code", ParamType.TEXT, pattern = "[A-Z]{3}")),
                fields =
                    listOf(
                        RecipeField("day", "tarih", FieldType.DATE, FieldCheck(CheckKind.DATE_ISO)),
                        RecipeField("price", "fiyat", FieldType.NUMBER, FieldCheck(CheckKind.RANGE, min = 0.0, max = 100.0)),
                    ),
            )
        val saved = runBlocking { r.api.save(table, mapOf("code" to "ZQX")) }
        assertTrue("$saved", saved is SaveOutcome.Saved)
        val rows = (runBlocking { r.api.call("fon_fiyat", mapOf("code" to "ZQX")) } as CallOutcome.Rows).rows
        assertEquals("2026-12-22", rows.first().jsonObject["day"]!!.jsonPrimitive.content)
        assertEquals(3.1234, rows.first().jsonObject["price"]!!.jsonPrimitive.content.toDouble(), 1e-9)
    }

    @Test fun `a call returns typed rows and serves fresh ones from memory`() {
        val r = savedRig()
        val first = r.call() as CallOutcome.Rows
        assertEquals(3, first.rows.size)
        val row = first.rows.first().jsonObject
        assertEquals("Fenerbahçe", row["home"]!!.jsonPrimitive.content)
        assertEquals("a goal is a whole number", "2", row["goalsHome"]!!.jsonPrimitive.content)
        assertEquals("2026-12-23", row["kickoff"]!!.jsonPrimitive.content)
        assertEquals("only the fields of the recipe", setOf("home", "goalsHome", "kickoff"), row.keys)
        val sent = r.net.seen.size
        assertTrue((r.call() as CallOutcome.Rows).fromCache)
        assertEquals(sent, r.net.seen.size)
    }

    @Test fun `rows that moved are repaired on the way and the same call brings them`() {
        val r = savedRig()
        r.net.answers[observed] = json("fikstur-api-moved.json")
        val answer = r.call()
        assertTrue("$answer", answer is CallOutcome.Rows && answer.healed != null && answer.rows.size == 3)
        val now = r.saved()
        assertEquals(2, now.version)
        assertEquals("data.items", now.rowsPath)
        assertEquals("data.matches", now.previous!!.rowsPath)
        assertEquals(0, now.failures)
    }

    @Test fun `a site that moved to a new address months later is found again`() {
        val r = savedRig()
        val today = "https://api.example-sports.test/v2/matches?league=tr1&day=2027-03-01"
        r.net.answers.remove(observed)
        r.net.answers[today] = json("fikstur-api-renamed-field.json")
        val api = r.withProbe(loaded(resource("fikstur-page.html"), today, fund))
        r.clock.now += 24 * hour
        val healed = runBlocking { api.repair(id) }
        assertTrue("$healed", healed is RepairOutcome.Healed)
        val now = r.saved()
        assertEquals("/v2/matches", now.request.path)
        assertEquals(mapOf("league" to "{league}", "day" to "{day}"), now.request.query)
        assertEquals("score.hostGoals", now.fields.single { it.name == "goalsHome" }.path)
        assertEquals("2027-03-01", now.sample["day"])
    }

    @Test fun `a dead host is trouble once and a repair the second time`() {
        val r = savedRig()
        r.net.answers[observed] = null
        r.net.answers[moved] = json("fikstur-api.json")
        val api = r.withProbe(loaded(resource("fikstur-page.html"), moved))
        assertTrue(runBlocking { api.call(id, sample) } is CallOutcome.RetryLater)
        val second = runBlocking { api.call(id, sample) }
        assertTrue("$second", second is CallOutcome.Rows && second.healed != null)
        assertEquals("/v2/matches", r.saved().request.path)
    }

    @Test fun `a phone without network never breaks a recipe and the last rows stay at hand`() {
        val r = savedRig()
        assertTrue(r.call() is CallOutcome.Rows)
        r.clock.now += 25 * hour
        val offline = SiteFetcher(r.net.transport, { throw UnknownHostException(it) }, r.clock::now) { r.clock.now += it }
        val api = SiteApi(r.store, offline, Scripted(ProbeOutcome.Failed("no network")), r.clock::now)
        repeat(4) { assertTrue(runBlocking { api.call(id, sample) } is CallOutcome.RetryLater) }
        assertEquals(RecipeStatus.OK, r.saved().status)
        r.net.answers[observed] = SiteReply(429, null, "text/plain", "", retryAfterSeconds = 600)
        val limited = r.call() as CallOutcome.RetryLater
        assertEquals(600_000L, limited.retryAfterMs)
        assertEquals(3, limited.last!!.rows.size)
    }

    @Test fun `two look-alike addresses refuse the repair and mark the recipe broken with a description`() {
        val mirror = "https://mirror.example-sports.test/v1/fixtures?league=tr1&day=2026-12-23"
        val second = "https://api2.example-sports.test/v1/fixtures?league=tr1&day=2026-12-23"
        val r = savedRig()
        r.net.answers.remove(observed)
        r.net.answers[mirror] = json("fikstur-api.json")
        r.net.answers[second] = json("fikstur-api.json")
        val outcome = runBlocking { r.withProbe(loaded(resource("fikstur-page.html"), mirror, second)).repair(id) }
        assertTrue("$outcome", outcome is RepairOutcome.Broken)
        val description = (outcome as RepairOutcome.Broken).description
        assertTrue(description, description.contains("look alike") && description.contains(id))
        assertEquals(RecipeStatus.BROKEN, r.saved().status)
        assertEquals(1, r.saved().version)
        val sent = r.net.seen.size
        assertTrue(r.call() is CallOutcome.Broken)
        assertEquals("a broken recipe is not asked again at once", sent, r.net.seen.size)
    }

    @Test fun `the background pass tries after one, six and twenty four hours, then gives up and says so`() {
        val r = savedRig()
        val api = r.withProbe(loaded("<p>boş</p>", fund))
        assertTrue(runBlocking { api.repair(id) } is RepairOutcome.Broken)
        assertTrue("just tried", !api.hasRepairDue())
        r.clock.now += hour
        assertTrue(api.hasRepairDue())
        assertTrue(runBlocking { api.repairWaiting() }.isEmpty())
        r.clock.now += 5 * hour
        assertTrue(!api.hasRepairDue())
        r.clock.now += hour
        val news = runBlocking { api.repairWaiting() }
        assertEquals(listOf(false), news.map { it.healed })
        r.clock.now += 48 * hour
        assertTrue("nobody is asked for ever", !api.hasRepairDue())
    }

    @Test fun `the background pass brings a broken recipe back`() {
        val r = savedRig()
        assertTrue(runBlocking { r.withProbe(loaded("<p>boş</p>", fund)).repair(id) } is RepairOutcome.Broken)
        r.net.answers[moved] = json("fikstur-api.json")
        r.clock.now += hour
        val news = runBlocking { r.withProbe(loaded("<p>x</p>", moved)).repairWaiting() }
        assertEquals(listOf(true), news.map { it.healed })
        assertEquals(RecipeStatus.OK, r.saved().status)
    }

    @Test fun `a page with no matching data leaves the recipe broken and says which fields it wanted`() {
        val r = savedRig()
        val outcome = runBlocking { r.withProbe(loaded("<p>boş</p>", fund)).repair(id) }
        assertTrue("$outcome", outcome is RepairOutcome.Broken)
        assertTrue((outcome as RepairOutcome.Broken).description.contains("goalsHome"))
    }

    @Test fun `a repair that cannot reach the page asks to be run later and does not count as a try`() {
        val r = savedRig()
        val outcome = runBlocking { r.withProbe(Scripted(ProbeOutcome.Failed("timeout"))).repair(id) }
        assertTrue("$outcome", outcome is RepairOutcome.Retry)
        assertEquals(RecipeStatus.OK, r.saved().status)
        assertEquals(0, r.saved().repairTries)
    }

    @Test fun `a robots disallow breaks the recipe at the next call and no data address is requested`() {
        val r = savedRig()
        r.net.answers["https://api.example-sports.test/robots.txt"] = SiteReply(200, null, "text/plain", "User-agent: *\nDisallow: /v1\n")
        r.clock.now += 25 * hour // robots.txt is kept for a day
        val before = r.net.seen.size
        assertTrue(r.call(mapOf("league" to "tr2", "day" to "2026-12-23")) is CallOutcome.Broken)
        val sent = r.net.seen.drop(before)
        assertTrue("sent: $sent", sent.all { it.endsWith("/robots.txt") })
        assertEquals(RecipeStatus.BROKEN, r.saved().status)
    }

    @Test fun `the daily cap stops calls without sending anything`() {
        val r = savedRig(dailyCap = 2)
        assertTrue(r.call() is CallOutcome.Rows)
        val sent = r.net.seen.size
        val capped = r.call(mapOf("league" to "tr2", "day" to "2026-12-23"))
        assertTrue("$capped", capped is CallOutcome.DailyCap)
        assertEquals(sent, r.net.seen.size)
    }

    @Test fun `undo puts the previous version back and delete removes the recipe`() {
        val r = savedRig()
        r.net.answers[observed] = json("fikstur-api-moved.json")
        assertTrue(r.call() is CallOutcome.Rows)
        assertEquals("data.items", r.saved().rowsPath)
        val undone = r.api.undo(id)
        assertTrue("$undone", undone is UndoOutcome.Done)
        assertEquals("data.matches", r.saved().rowsPath)
        assertEquals(1, r.saved().version)
        assertTrue(r.api.delete(id))
        assertNull(r.store.get(id))
        assertTrue(r.call() is CallOutcome.NotFound)
    }
}
