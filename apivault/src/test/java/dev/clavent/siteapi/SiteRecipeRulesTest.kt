package dev.clavent.siteapi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteRecipeRulesTest {
    private fun fixtures() =
        SiteRecipe(
            id = "fikstur_lig",
            name = "Lig fikstürü",
            pageUrl = "https://example-sports.test/fikstur",
            request = RecipeRequest(host = "api.example-sports.test", path = "/v1/fixtures", query = mapOf("league" to "{league}", "day" to "{day}")),
            params =
                listOf(
                    RecipeParam("league", ParamType.ENUM, values = listOf("tr1", "tr2")),
                    RecipeParam("day", ParamType.DATE),
                ),
            rowsPath = "data.matches",
            fields =
                listOf(
                    RecipeField("home", "home.name", FieldType.TEXT, FieldCheck(CheckKind.NON_BLANK)),
                    RecipeField("goals", "score.full", FieldType.NUMBER, FieldCheck(CheckKind.RANGE, min = 0.0, max = 30.0)),
                    RecipeField("kickoff", "date", FieldType.DATE, FieldCheck(CheckKind.DATE_ISO)),
                ),
        )

    private fun errors(recipe: SiteRecipe) = SiteRecipeRules.validate(recipe)

    @Test fun `a well formed recipe has no errors`() {
        assertEquals(emptyList<String>(), errors(fixtures()))
    }

    @Test fun `ids and names are checked`() {
        assertTrue(errors(fixtures().copy(id = "Fikstur")).any { it.contains("id") })
        assertTrue(errors(fixtures().copy(id = "a")).any { it.contains("id") })
        assertTrue(errors(fixtures().copy(name = "")).any { it.contains("name") })
        assertTrue(errors(fixtures().copy(name = "x\u0007y")).any { it.contains("name") })
    }

    @Test fun `each field has exactly one check that fits its type`() {
        val numberWithText = fixtures().copy(fields = listOf(RecipeField("goals", "score", FieldType.NUMBER, FieldCheck(CheckKind.NON_BLANK))))
        assertTrue(errors(numberWithText).any { it.contains("goals") && it.contains("check") })
        val badRange = fixtures().copy(fields = listOf(RecipeField("goals", "score", FieldType.NUMBER, FieldCheck(CheckKind.RANGE, min = 5.0, max = 1.0))))
        assertTrue(errors(badRange).any { it.contains("goals") })
        val dateWithRange = fixtures().copy(fields = listOf(RecipeField("day", "d", FieldType.DATE, FieldCheck(CheckKind.RANGE, min = 0.0, max = 1.0))))
        assertTrue(errors(dateWithRange).any { it.contains("day") })
        val textPattern = fixtures().copy(fields = listOf(RecipeField("code", "c", FieldType.TEXT, FieldCheck(CheckKind.PATTERN, pattern = "[A-Z]{2}"))))
        assertEquals(emptyList<String>(), errors(textPattern.copy(params = textPattern.params)))
    }

    @Test fun `field names are unique and at least one field exists`() {
        val dup = fixtures().copy(fields = fixtures().fields + fixtures().fields.first())
        assertTrue(errors(dup).any { it.contains("twice") || it.contains("unique") || it.contains("duplicate") })
        assertTrue(errors(fixtures().copy(fields = emptyList())).isNotEmpty())
    }

    @Test fun `placeholders must be declared and every declared parameter must be used`() {
        val undeclared = fixtures().copy(request = fixtures().request.copy(query = mapOf("league" to "{league}", "day" to "{day}", "x" to "{team}")))
        assertTrue(errors(undeclared).any { it.contains("team") })
        val unused = fixtures().copy(params = fixtures().params + RecipeParam("extra", ParamType.ENUM, values = listOf("a")))
        assertTrue(errors(unused).any { it.contains("extra") })
    }

    @Test fun `path rules need an https host, no query in the path, no dot segments and no IP literal`() {
        assertTrue(errors(fixtures().copy(request = fixtures().request.copy(path = "/v1/../x"))).isNotEmpty())
        assertTrue(errors(fixtures().copy(request = fixtures().request.copy(path = "/a?b=1"))).isNotEmpty())
        assertTrue(errors(fixtures().copy(request = fixtures().request.copy(path = "no-slash"))).isNotEmpty())
        assertTrue(errors(fixtures().copy(request = fixtures().request.copy(host = "10.0.0.5"))).isNotEmpty())
        assertTrue(errors(fixtures().copy(request = fixtures().request.copy(host = "api.example.test:8443"))).isNotEmpty())
        assertTrue(errors(fixtures().copy(request = fixtures().request.copy(host = "user@api.example.test"))).isNotEmpty())
    }

    @Test fun `query keys that look like secrets are refused as recipe content`() {
        listOf("token", "api_key", "apikey", "signature", "sig", "session", "sessionid", "auth", "password", "access_token")
            .forEach { key ->
                val recipe = fixtures().copy(request = fixtures().request.copy(query = mapOf(key to "{day}", "league" to "{league}")))
                assertTrue("$key should be refused", errors(recipe).any { it.contains(key) || it.contains("secret") })
            }
    }

    @Test fun `a literal value that looks like a token is refused`() {
        val recipe = fixtures().copy(request = fixtures().request.copy(query = mapOf("q" to "Z9x2Kq7LmP0aRt5VbN8cYw3H", "league" to "{league}", "day" to "{day}")))
        assertTrue(errors(recipe).any { it.contains("secret") || it.contains("token") })
    }

    @Test fun `parameter declarations are checked`() {
        val noRange = fixtures().copy(params = listOf(RecipeParam("league", ParamType.INTEGER), RecipeParam("day", ParamType.DATE)))
        assertTrue(errors(noRange).any { it.contains("league") })
        val freeText = fixtures().copy(params = listOf(RecipeParam("league", ParamType.TEXT), RecipeParam("day", ParamType.DATE)))
        assertTrue(errors(freeText).any { it.contains("league") && it.contains("pattern") })
        val emptyEnum = fixtures().copy(params = listOf(RecipeParam("league", ParamType.ENUM), RecipeParam("day", ParamType.DATE)))
        assertTrue(errors(emptyEnum).any { it.contains("league") })
    }

    @Test fun `freshness, daily cap and note have bounds`() {
        assertTrue(errors(fixtures().copy(freshSeconds = 10)).any { it.contains("fresh") })
        assertTrue(errors(fixtures().copy(dailyCap = 0)).any { it.contains("daily") })
        assertTrue(errors(fixtures().copy(dailyCap = 10_000)).any { it.contains("daily") })
        assertTrue(errors(fixtures().copy(note = "a".repeat(SiteRecipeRules.MAX_NOTE + 1))).any { it.contains("note") })
    }

    @Test fun `values are typed and every parameter is required`() {
        val recipe = fixtures().copy(params = listOf(RecipeParam("league", ParamType.ENUM, values = listOf("tr1")), RecipeParam("day", ParamType.DATE)))
        assertEquals(emptyList<String>(), SiteRecipeRules.checkValues(recipe, mapOf("league" to "tr1", "day" to "2026-12-23")))
        assertTrue(SiteRecipeRules.checkValues(recipe, mapOf("league" to "tr2", "day" to "2026-12-23")).any { it.contains("league") })
        assertTrue(SiteRecipeRules.checkValues(recipe, mapOf("league" to "tr1", "day" to "23.12.2026")).any { it.contains("day") })
        assertTrue(SiteRecipeRules.checkValues(recipe, mapOf("league" to "tr1")).any { it.contains("day") })
        assertTrue(SiteRecipeRules.checkValues(recipe, mapOf("league" to "tr1", "day" to "2026-12-23", "x" to "1")).any { it.contains("x") })
    }

    @Test fun `integer and text values follow their declarations`() {
        val recipe =
            fixtures().copy(
                params =
                    listOf(
                        RecipeParam("league", ParamType.INTEGER, min = 1, max = 99),
                        RecipeParam("day", ParamType.TEXT, pattern = "[a-z]{3}"),
                    ),
            )
        assertEquals(emptyList<String>(), SiteRecipeRules.checkValues(recipe, mapOf("league" to "42", "day" to "abc")))
        assertTrue(SiteRecipeRules.checkValues(recipe, mapOf("league" to "100", "day" to "abc")).isNotEmpty())
        assertTrue(SiteRecipeRules.checkValues(recipe, mapOf("league" to "4x", "day" to "abc")).isNotEmpty())
        assertTrue(SiteRecipeRules.checkValues(recipe, mapOf("league" to "4", "day" to "ABC")).isNotEmpty())
        assertTrue(SiteRecipeRules.checkValues(recipe, mapOf("league" to "4", "day" to "a&b")).isNotEmpty())
    }
}
