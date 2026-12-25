package dev.clavent.backup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.xml.parsers.DocumentBuilder
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.ParserConfigurationException

class PrefsFilterTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun prefsXml(vararg entries: String): File {
        val body =
            entries.joinToString("") { entry ->
                val name = entry.substringBefore("=")
                val value = entry.substringAfter("=")
                "<string name=\"$name\">$value</string>"
            }
        val text = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map>$body</map>"
        return File(tmp.root, "prefs.xml").apply { writeText(text) }
    }

    @Test fun secretKeyNamesAreDetectedBySegment() {
        val secrets =
            listOf("api_key", "typesafe_api_key", "binance_secret", "device_unlock_pin", "authToken", "app_pw")
        secrets.forEach { name ->
            assertTrue("$name must be secret", SecretNames.isSecretKeyName(name))
        }
    }

    @Test fun ordinaryKeyNamesAreNotSecrets() {
        listOf("theme", "monkey", "proactiveReqCount", "spin", "keyboardLayout").forEach { name ->
            assertFalse("$name must not be secret", SecretNames.isSecretKeyName(name))
        }
    }

    @Test fun filterDropsSecretEntriesAndKeepsTheRest() {
        val input =
            prefsXml(
                "theme=DARK",
                "api_key=gizli-anahtar-degeri",
                "userName=Ali",
            )
        val out = File(tmp.root, "filtered.xml")
        PrefsFilter.filter(input, out)
        val text = out.readText()
        assertTrue(text.contains("DARK"))
        assertTrue(text.contains("Ali"))
        assertFalse(text.contains("api_key"))
        assertFalse(text.contains("gizli-anahtar-degeri"))
    }

    @Test fun secretsPrefsFileIsExcludedByName() {
        assertTrue(SecretNames.isExcludedPrefs("secrets"))
        assertFalse(SecretNames.isExcludedPrefs("settings"))
    }

    /** Android's parser throws on these JAXP setters (device crash 2026-12-12); the filter must still work. */
    @Test fun filterWorksWhenTheParserRejectsHardeningSetters() {
        val input = prefsXml("theme=dark", "api_key=sk-123")
        val output = File(tmp.root, "out.xml")
        PrefsFilter.filter(input, output) { AndroidLikeFactory() }
        val text = output.readText()
        assertTrue(text.contains("theme"))
        assertFalse(text.contains("sk-123"))
    }

    private class AndroidLikeFactory : DocumentBuilderFactory() {
        private val real = DocumentBuilderFactory.newInstance()

        override fun newDocumentBuilder(): DocumentBuilder = real.newDocumentBuilder()

        override fun setAttribute(
            name: String?,
            value: Any?,
        ) = throw IllegalArgumentException(name)

        override fun getAttribute(name: String?): Any = throw IllegalArgumentException(name)

        override fun setFeature(
            name: String?,
            value: Boolean,
        ) = throw ParserConfigurationException(name)

        override fun getFeature(name: String?): Boolean = throw ParserConfigurationException(name)

        override fun setXIncludeAware(state: Boolean) = throw UnsupportedOperationException(ANDROID_MESSAGE)

        private companion object {
            const val ANDROID_MESSAGE = "This parser does not support specification \"Unknown\" version \"0.0\""
        }
    }

    /** ADR-0067: `api_key.<serviceId>` entries (in the excluded `secrets` file) stay out of backups. */
    @Test fun apiVaultKeyNamesAreSecrets() {
        assertTrue(SecretNames.isSecretKeyName("api_key.live-football-api"))
        assertTrue(SecretNames.isSecretKeyName("api_key.acme-weather"))
    }
}
