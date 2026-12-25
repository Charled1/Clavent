package dev.clavent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * OpenCode audit P0.4: counts read "1 turns" because a number was glued to a fixed English plural. Counted nouns are
 * <plurals> (English one/other, Turkish other: Turkish keeps the noun singular after a number).
 */
class PluralsTest {
    private fun plurals(dir: String): Map<String, Map<String, String>> {
        val xml = File("src/main/res/$dir/plurals.xml").readText()
        return Regex("<plurals name=\"([a-z_]+)\">(.*?)</plurals>", RegexOption.DOT_MATCHES_ALL).findAll(xml).associate { m ->
            m.groupValues[1] to
                Regex("<item quantity=\"([a-z]+)\">(.*?)</item>").findAll(m.groupValues[2]).associate { it.groupValues[1] to it.groupValues[2] }
        }
    }

    private val counted =
        listOf(
            "steps",
            "turns",
            "tokens",
            "chats_deleted",
            "days",
            "models_found",
            "memories_deleted",
            "memories_exported",
        )

    @Test
    fun `every counted noun has English one and other and a Turkish other`() {
        val en = plurals("values")
        val tr = plurals("values-tr")
        assertEquals(en.keys, tr.keys)
        counted.forEach { name ->
            val e = en[name] ?: error("missing plurals $name")
            assertTrue(name, e.keys.containsAll(listOf("one", "other")))
            assertTrue(name, e.values.all { it.contains("%d") || it.contains("%1\$d") })
            assertTrue(name, tr[name]!!.containsKey("other"))
        }
        assertEquals("%d turn", en["turns"]!!["one"])
        assertEquals("%d tur", tr["turns"]!!["other"])
    }

    @Test
    fun `no English string glues a number to a fixed plural noun`() {
        val glued = Regex("%\\d\\\$d (steps|turns|tokens|chats|days|models|coins|candidates)\\b")
        File("src/main/res/values").listFiles { f -> f.name.startsWith("strings") }!!.forEach { f ->
            // An <item quantity="…"> is already the counted form.
            f.readLines().filter { glued.containsMatchIn(it) && !it.contains("<item quantity=") }.forEach { error("${f.name}: $it") }
        }
    }
}
