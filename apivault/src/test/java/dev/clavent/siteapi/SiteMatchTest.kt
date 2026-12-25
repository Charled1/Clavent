package dev.clavent.siteapi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteMatchTest {
    private fun resource(name: String): String = checkNotNull(javaClass.classLoader.getResource("siteapi/$name")) { "missing fixture $name" }.readText()

    private val oldUrl = "https://api.example-sports.test/v1/fixtures?league=tr1&day=2026-12-23"

    private val fields =
        listOf(
            RecipeField("home", "home.name", FieldType.TEXT, FieldCheck(CheckKind.NON_BLANK)),
            RecipeField("goalsHome", "score.home", FieldType.NUMBER, FieldCheck(CheckKind.RANGE, min = 0.0, max = 30.0)),
            RecipeField("kickoff", "date", FieldType.DATE, FieldCheck(CheckKind.DATE_ISO)),
        )

    /** The shape of the last good answer: goals were 0 to 2 in the sample. */
    private val shape =
        listOf(
            ShapeField("home", FieldType.TEXT),
            ShapeField("goalsHome", FieldType.NUMBER, min = 0.0, max = 2.0),
            ShapeField("kickoff", FieldType.DATE),
        )

    private val params = listOf(RecipeParam("league", ParamType.ENUM, values = listOf("tr1")), RecipeParam("day", ParamType.DATE))
    private val sample = mapOf("league" to "tr1", "day" to "2026-12-23")

    private fun recipe(
        fields: List<RecipeField> = this.fields,
        params: List<RecipeParam> = this.params,
        request: RecipeRequest = RecipeRequest("api.example-sports.test", "/v1/fixtures", mapOf("league" to "{league}", "day" to "{day}")),
        rowsPath: String = "data.matches",
    ) = SiteRecipe("lig", "Lig", "https://example-sports.test/fikstur", request, params, rowsPath = rowsPath, fields = fields)

    private val fund = recipe(params = emptyList(), request = RecipeRequest("fund.example-sports.test", "/old"), rowsPath = "fund.rows")

    private fun candidates(
        url: String,
        file: String,
    ) = SiteCandidates.fromNetworkJson(url, resource(file))

    @Test fun `the same shape at the old address matches with the old paths`() {
        val c = candidates(oldUrl, "fikstur-api.json").single()
        val outcome = SiteMatch.matchOne(c, fields, shape)
        assertTrue("$outcome", outcome is MatchOutcome.Full)
        val full = outcome as MatchOutcome.Full
        assertEquals(mapOf("home" to "home.name", "goalsHome" to "score.home", "kickoff" to "date"), full.paths)
    }

    @Test fun `moved rows still match, the new row path comes from the candidate`() {
        val c = candidates(oldUrl, "fikstur-api-moved.json").single()
        assertEquals("data.items", c.rowsPath)
        val full = SiteMatch.matchOne(c, fields, shape) as MatchOutcome.Full
        assertEquals("home.name", full.paths.getValue("home"))
    }

    @Test fun `a renamed field is found by its unique name token and its type and range`() {
        val c = candidates(oldUrl, "fikstur-api-renamed-field.json").single()
        val full = SiteMatch.matchOne(c, fields, shape) as MatchOutcome.Full
        assertEquals("score.hostGoals", full.paths.getValue("goalsHome"))
        assertEquals("date", full.paths.getValue("kickoff"))
    }

    @Test fun `a value outside the sample range does not match`() {
        val wide = """{"data":{"matches":[{"home":{"name":"A"},"score":{"home":90},"date":"2026-12-23"}]}}"""
        val c = SiteCandidates.fromNetworkJson(oldUrl, wide).single()
        assertTrue(SiteMatch.matchOne(c, fields, shape) is MatchOutcome.Partial)
    }

    @Test fun `a check that fails on any row does not match`() {
        val bad = """{"data":{"matches":[{"home":{"name":"A"},"score":{"home":1},"date":"2026-12-23"},{"home":{"name":""},"score":{"home":1},"date":"2026-12-23"}]}}"""
        val c = SiteCandidates.fromNetworkJson(oldUrl, bad).single()
        assertTrue(SiteMatch.matchOne(c, fields, shape) is MatchOutcome.Partial)
    }

    @Test fun `a shape with no matching value type does not match`() {
        val other = """{"data":{"matches":[{"title":"x","n":"y"}]}}"""
        val c = SiteCandidates.fromNetworkJson(oldUrl, other).single()
        assertTrue(SiteMatch.matchOne(c, fields, shape) is MatchOutcome.Partial)
    }

    private fun decide(vararg urls: String) = SiteMatch.decide(urls.map { SiteMatch.matchOne(candidates(it, "fikstur-api.json").single(), fields, shape) }, recipe(), sample)

    @Test fun `one full match switches, the old address wins over its look-alikes, two new look-alikes refuse`() {
        val query = "league=tr1&day=2026-12-23"
        assertTrue(decide("https://api.example-sports.test/v2/x?$query") is HealDecision.Switch)
        val kept = decide("https://api.example-sports.test/v2/x?$query", oldUrl) as HealDecision.Switch
        assertEquals("/v1/fixtures", kept.request.path)
        assertEquals(HealDecision.Ambiguous(2), decide("https://api.example-sports.test/v2/x?$query", "https://api.example-sports.test/v2/y?$query"))
        assertEquals(HealDecision.NoParameters, decide("https://api.example-sports.test/v2/all"))
    }

    @Test fun `goals that were all zero may become three, and a daily change may turn positive`() {
        val zero = listOf(ShapeField("home", FieldType.TEXT), ShapeField("goalsHome", FieldType.NUMBER, 0.0, 0.0), ShapeField("kickoff", FieldType.DATE))
        assertTrue(SiteMatch.matchOne(candidates(oldUrl, "fikstur-api.json").single(), fields, zero) is MatchOutcome.Full)
        val change = listOf(RecipeField("change", "c", FieldType.NUMBER, FieldCheck(CheckKind.RANGE, min = -100.0, max = 100.0)))
        val up = SiteCandidates.fromNetworkJson(oldUrl, """[{"c":2.5}]""").single()
        assertTrue(SiteMatch.matchOne(up, change, listOf(ShapeField("change", FieldType.NUMBER, -1.5, -0.2))) is MatchOutcome.Full)
    }

    @Test fun `an optional score that nobody has yet does not stop the match`() {
        val open = fields.map { if (it.name == "goalsHome") it.copy(optional = true) else it }
        val none = """[{"home":{"name":"A"},"score":{"home":null},"date":"2026-12-24"}]"""
        val full = SiteMatch.matchOne(SiteCandidates.fromNetworkJson(oldUrl, none).single(), open, shape) as MatchOutcome.Full
        assertEquals("score.home", full.paths.getValue("goalsHome"))
        assertTrue(SiteMatch.matchOne(SiteCandidates.fromNetworkJson(oldUrl, none).single(), fields, shape) is MatchOutcome.Partial)
    }

    @Test fun `no full match means no switch`() {
        val other = candidates("https://api.example-sports.test/fon", "fon-api.json").single()
        assertEquals(HealDecision.NoMatch, SiteMatch.decide(listOf(SiteMatch.matchOne(other, fields, shape)), recipe(), sample))
        assertEquals(HealDecision.NoMatch, SiteMatch.decide(emptyList(), recipe(), sample))
    }

    @Test fun `a candidate address is turned back into a template from the sample values`() {
        val moved = SiteMatch.templateOf("https://api.example-sports.test/v2/matches?league=tr1&day=2026-12-23", sample, params)!!
        assertEquals("/v2/matches", moved.path)
        assertEquals(mapOf("league" to "{league}", "day" to "{day}"), moved.query)
        val fund = SiteMatch.templateOf("https://api.example-sports.test/v1/fund/ZQX/prices", mapOf("code" to "ZQX"), listOf(RecipeParam("code", ParamType.ENUM, values = listOf("ZQX"))))!!
        assertEquals("/v1/fund/{code}/prices", fund.path)
    }

    @Test fun `the page shows today, not the saved day, and an equal literal value stays a literal`() {
        val later = SiteMatch.templateOf("https://api.example-sports.test/v2/tr1.json?d=2027-03-01&page=1", sample, params)!!
        assertEquals("/v2/{league}.json", later.path)
        assertEquals(mapOf("d" to "{day}", "page" to "1"), later.query)
        val week = listOf(RecipeParam("week", ParamType.INTEGER, min = 1, max = 40))
        val old = RecipeRequest("api.example-sports.test", "/v1", mapOf("week" to "{week}", "page" to "1"))
        val moved = SiteMatch.templateOf("https://api.example-sports.test/v2?week=1&page=1", mapOf("week" to "1"), week, old)!!
        assertEquals(mapOf("week" to "{week}", "page" to "1"), moved.query)
        assertEquals("two places, no old one to go by", null, SiteMatch.templateOf("https://api.example-sports.test/v2?a=1&b=1", mapOf("week" to "1"), week))
    }

    @Test fun `addresses are the same in any order and spelling, not with another value`() {
        assertTrue(SiteMatch.sameAddress("https://a.test/x?p=1&f%5Bg%5D=2", "https://A.test/x?f[g]=2&p=1"))
        assertTrue(!SiteMatch.sameAddress("https://a.test/x?p=1", "https://a.test/x?p=2"))
    }

    private val fundFields =
        listOf(
            RecipeField("kickoff", "date", FieldType.DATE, FieldCheck(CheckKind.DATE_ISO)),
            RecipeField("price", "price", FieldType.NUMBER, FieldCheck(CheckKind.RANGE, min = 0.0, max = 1000.0)),
        )

    /** The last good fund answer had prices between 3 and 4. */
    private val fundShape =
        listOf(
            ShapeField("kickoff", FieldType.DATE),
            ShapeField("price", FieldType.NUMBER, min = 3.0, max = 4.0),
        )

    @Test fun `two look-alike fund tables refuse the switch`() {
        val first = candidates("https://fund.example-sports.test/fon", "fon-api.json").single()
        val second = candidates("https://fund.example-sports.test/fon-mirror", "fon-api-alt.json").single()
        val decision =
            SiteMatch.decide(listOf(SiteMatch.matchOne(first, fundFields, fundShape), SiteMatch.matchOne(second, fundFields, fundShape)), fund, emptyMap())
        assertEquals(HealDecision.Ambiguous(2), decision)
    }

    @Test fun `a renamed fund value field is found by its only numeric leaf`() {
        val renamed = """{"fund":{"code":"ZQX","rows":[{"date":"2026-12-22","unit":3.12},{"date":"2026-12-19","unit":3.11}]}}"""
        val c = SiteCandidates.fromNetworkJson("https://fund.example-sports.test/fon", renamed).single()
        val full = SiteMatch.matchOne(c, fundFields, fundShape) as MatchOutcome.Full
        assertEquals("unit", full.paths.getValue("price"))
        assertEquals("date", full.paths.getValue("kickoff"))
        assertTrue(SiteMatch.decide(listOf(full), fund, emptyMap()) is HealDecision.Switch)
    }

    @Test fun `a moved fund address becomes a template with its code placeholder`() {
        val params = listOf(RecipeParam("code", ParamType.ENUM, values = listOf("ZQX")))
        val moved = SiteMatch.templateOf("https://fund.example-sports.test/v2/fon?code=ZQX", mapOf("code" to "ZQX"), params)!!
        assertEquals("/v2/fon", moved.path)
        assertEquals(mapOf("code" to "{code}"), moved.query)
    }
}
