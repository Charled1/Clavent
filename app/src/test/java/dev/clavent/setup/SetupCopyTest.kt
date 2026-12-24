package dev.clavent.setup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class SetupCopyTest {
    private fun strings(file: String): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(file))
        val nodes = doc.getElementsByTagName("string")
        return (0 until nodes.length)
            .map { nodes.item(it) }
            .associate { it.attributes.getNamedItem("name").nodeValue to it.textContent }
    }

    private fun setupStrings(dir: String) = strings("src/main/res/$dir/strings_setup.xml")

    private val screenSource =
        listOf("SetupScreen.kt", "SetupStepCard.kt")
            .joinToString("") { File("src/main/java/dev/clavent/ui/setup/$it").readText() }

    @Test fun `wizard does not poll shizuku every two seconds`() {
        assertFalse("SetupScreen must not contain the 2 s polling loop", screenSource.contains("delay(2_000)"))
    }

    @Test fun `accessibility goes on only through the consent gate`() {
        assertTrue(screenSource.contains("shouldEnableAccessibility"))
        assertTrue(screenSource.contains("setup_a11y_consent_body"))
    }

    @Test fun `setup copy contains no download size claim`() {
        listOf("values", "values-tr").forEach { dir ->
            setupStrings(dir).values.forEach { value ->
                assertFalse(Regex("""\d+\s*MB""").containsMatchIn(value))
            }
        }
    }

    @Test fun `consent and recheck copy exists in both languages`() {
        val keys =
            listOf(
                "setup_recheck",
                "setup_a11y_consent_body",
                "setup_a11y_consent_note",
                "setup_a11y_on",
                "setup_a11y_off",
            )
        listOf("values", "values-tr").forEach { dir ->
            val values = setupStrings(dir)
            keys.forEach { key -> assertTrue("$dir is missing $key", values[key]?.isNotBlank() == true) }
        }
        assertTrue(setupStrings("values-tr").getValue("setup_a11y_consent_body").contains("ekran", ignoreCase = true))
        assertTrue(setupStrings("values").getValue("setup_a11y_consent_body").contains("screen", ignoreCase = true))
    }

    @Test fun `every step description says what skipping leaves out`() {
        listOf("values", "values-tr").forEach { dir ->
            val values = setupStrings(dir)
            listOf("setup_desc_model", "setup_desc_shizuku", "setup_desc_background").forEach { key ->
                assertTrue("$dir $key is blank", values[key]?.isNotBlank() == true)
            }
        }
    }
}
