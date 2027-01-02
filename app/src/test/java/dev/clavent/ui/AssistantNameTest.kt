package dev.clavent.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** The visible assistant is Clavent; "Claude" stays only where it names the legacy Claude Code engine. */
class AssistantNameTest {
    private fun strings(dir: String): Map<String, String> {
        val files = File("src/main/res/$dir").listFiles { f -> f.name.startsWith("strings") && f.name.endsWith(".xml") }.orEmpty()
        return files.flatMap { f ->
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f)
            val nodes = doc.getElementsByTagName("string")
            (0 until nodes.length).map { nodes.item(it) }.map { it.attributes.getNamedItem("name").nodeValue to it.textContent }
        }.toMap()
    }

    private val en = strings("values")
    private val tr = strings("values-tr")

    @Test fun `app is called Clavent in both languages`() {
        // While it is tried beside today's Clavent it wears another name on the phone; it goes back with the merge.
        val name = if ("applicationId = \"dev.clavent.yeni\"" in File("build.gradle.kts").readText()) "Clavent Yeni" else "Clavent"
        assertEquals(name, en["app_name"])
        assertEquals(name, tr["app_name"])
    }

    @Test fun `no string value names the assistant Orion`() {
        val word = Regex("""\bOrion\b""", RegexOption.IGNORE_CASE)
        listOf("en" to en, "tr" to tr).forEach { (lang, m) ->
            val bad = m.filter { (_, v) -> word.containsMatchIn(v) }.keys.sorted()
            assertTrue("$lang still says Orion: $bad", bad.isEmpty())
        }
    }

    @Test fun `assistant strings never say Claude`() {
        val word = Regex("""\bClaude\b""")
        listOf("en" to en, "tr" to tr).forEach { (lang, m) ->
            val bad = m.filter { (k, v) -> k !in LEGACY_ENGINE_KEYS && word.containsMatchIn(v) }.keys.sorted()
            assertTrue("$lang still says Claude: $bad", bad.isEmpty())
        }
    }

    @Test fun `every english string has a turkish one`() {
        val missing = en.keys.filter { it !in tr }.sorted()
        assertTrue("missing in values-tr: $missing", missing.isEmpty())
    }

    companion object {
        /** Strings where "Claude" names the legacy Claude Code engine (old sessions), not the assistant. */
        val LEGACY_ENGINE_KEYS: Set<String> =
            setOf(
                "legacy_engine_disabled",
                // Names the third-party Claude Code CLI the user connects from a PC, not the assistant.
                "pc_connect_copy_claude",
                // Says which services allow a sign-in with a monthly plan.
                "chatgpt_others",
            )
    }
}
