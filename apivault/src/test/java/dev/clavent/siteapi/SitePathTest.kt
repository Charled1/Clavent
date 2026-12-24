package dev.clavent.siteapi

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SitePathTest {
    private fun json(text: String): JsonElement = Json.parseToJsonElement(text)

    @Test fun `empty path means the root`() {
        assertEquals(emptyList<PathStep>(), SitePath.parse("")!!)
    }

    @Test fun `keys and indices parse in order`() {
        assertEquals(
            listOf(PathStep.Key("data"), PathStep.Key("items"), PathStep.Index(0), PathStep.Key("name")),
            SitePath.parse("data.items[0].name"),
        )
        assertEquals(listOf(PathStep.Index(2), PathStep.Index(1)), SitePath.parse("[2][1]"))
    }

    @Test fun `wildcards, empty segments and odd brackets are refused`() {
        listOf("data[*]", "a[*].b", "data..items", ".data", "data.", "a[x]", "a[0", "a]b", "[0]x", "a b", "a[]").forEach {
            assertNull("$it should be refused", SitePath.parse(it))
        }
    }

    @Test fun `a rows path goes through every group and a group without rows adds none`() {
        val steps = SitePath.parseRows("leagues[*].matches")!!
        val root = json("""{"leagues":[{"name":"A","matches":[{"id":1},{"id":2}]},{"name":"B"},{"name":"C","matches":[{"id":3}]}]}""")
        assertEquals(3, SitePath.rows(root, steps)!!.size)
        assertNull("no group has it", SitePath.rows(json("""{"leagues":[{"games":[]}]}"""), steps))
        assertEquals(0, SitePath.rows(json("""{"leagues":[]}"""), steps)!!.size)
    }

    @Test fun `keys with Turkish letters, digits and at signs are plain keys`() {
        listOf("maç.gün", "teams.1.name", "@graph").forEach { assertTrue(it, SitePath.parse(it) != null) }
    }

    @Test fun `a moment keeps its clock and offset, a day stays a day`() {
        assertEquals("2026-12-23T20:00:00+03:00", SitePath.moment("2026-12-23T20:00:00+03:00"))
        assertEquals("2026-12-23T17:00:00Z", SitePath.moment("2026-12-23 17:00:00Z"))
        assertEquals("2026-12-23", SitePath.moment("23.12.2026"))
        listOf("2026-13-01T10:00", "2026-12-23T25:00", "20:00", "bugün").forEach { assertNull(it, SitePath.moment(it)) }
    }

    @Test fun `numbers lose their percent or currency mark`() {
        fun number(text: String) = SitePath.number(kotlinx.serialization.json.JsonPrimitive(text))
        assertEquals(12.3, number("%12,3")!!, 1e-9)
        assertEquals(1234.56, number("1.234,56 TL")!!, 1e-9)
        assertEquals(5.0, number("₺5")!!, 1e-9)
        assertNull(number("TL"))
    }

    @Test fun `overlong or too deep paths are refused`() {
        assertNull(SitePath.parse("a".repeat(SitePath.MAX_LENGTH + 1)))
        assertNull(SitePath.parse((1..SitePath.MAX_STEPS + 1).joinToString(".") { "k$it" }))
    }

    @Test fun `read walks objects and arrays and treats null as missing`() {
        val root = json("""{"data":{"items":[{"name":"A","score":null}]}}""")
        assertEquals("A", SitePath.read(root, SitePath.parse("data.items[0].name")!!)?.let { (it as kotlinx.serialization.json.JsonPrimitive).content })
        assertNull(SitePath.read(root, SitePath.parse("data.items[0].score")!!))
        assertNull(SitePath.read(root, SitePath.parse("data.items[3]")!!))
        assertNull(SitePath.read(root, SitePath.parse("data.name")!!))
    }

    @Test fun `numbers accept Turkish decimal comma and thousands dot`() {
        assertEquals(12.5, SitePath.number(json("\"12,5\"").let { it as kotlinx.serialization.json.JsonPrimitive })!!, 1e-9)
        assertEquals(1234.56, SitePath.number(json("\"1.234,56\"") as kotlinx.serialization.json.JsonPrimitive)!!, 1e-9)
        assertEquals(7.0, SitePath.number(json("7") as kotlinx.serialization.json.JsonPrimitive)!!, 1e-9)
        assertEquals(3.25, SitePath.number(json("\"3.25\"") as kotlinx.serialization.json.JsonPrimitive)!!, 1e-9)
        assertNull(SitePath.number(json("\"abc\"") as kotlinx.serialization.json.JsonPrimitive))
        assertNull(SitePath.number(json("true") as kotlinx.serialization.json.JsonPrimitive))
    }

    @Test fun `dates accept ISO and dd dot MM dot yyyy only`() {
        assertEquals(LocalDate.of(2026, 12, 23), SitePath.date("2026-12-23"))
        assertEquals(LocalDate.of(2026, 12, 23), SitePath.date("23.12.2026"))
        assertNull(SitePath.date("2026-02-30"))
        assertNull(SitePath.date("23/12/2026"))
        assertNull(SitePath.date("yesterday"))
    }

    @Test fun `type inference puts each primitive in its class`() {
        assertEquals(FieldType.NUMBER, SitePath.inferType(json("3.5") as kotlinx.serialization.json.JsonPrimitive))
        assertEquals(FieldType.NUMBER, SitePath.inferType(json("\"3,5\"") as kotlinx.serialization.json.JsonPrimitive))
        assertEquals(FieldType.DATE, SitePath.inferType(json("\"2026-12-23\"") as kotlinx.serialization.json.JsonPrimitive))
        assertEquals(FieldType.TEXT, SitePath.inferType(json("\"Galatasaray\"") as kotlinx.serialization.json.JsonPrimitive))
        assertTrue(SitePath.inferType(json("\"  \"") as kotlinx.serialization.json.JsonPrimitive) == FieldType.TEXT)
    }
}
