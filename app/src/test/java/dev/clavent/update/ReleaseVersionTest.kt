package dev.clavent.update

import dev.clavent.ui.settings.ReleaseEntry
import dev.clavent.ui.settings.parseReleaseNotes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Properties

/** Every version goes out with its notes, in both languages (user 2026-12-24). */
class ReleaseVersionTest {
    private val version = Properties().apply { File("../version.properties").reader().use { load(it) } }.getProperty("name").trim()

    private fun newest(folder: String): ReleaseEntry {
        val xml = File("src/main/res/$folder/strings_stitch_settings.xml").readText()
        val lines = xml.substringAfter("name=\"release_notes_lines\">").substringBefore("</string-array>")
        return parseReleaseNotes(Regex("<item>(.*?)</item>").findAll(lines).map { it.groupValues[1] }.toList()).first()
    }

    @Test fun `the version has three numbers`() = assertTrue(version, Regex("""\d+\.\d+\.\d+""").matches(version))

    @Test fun `the newest notes belong to this version and say the same in both languages`() {
        val english = newest("values")
        val turkish = newest("values-tr")
        assertEquals(version, english.version)
        assertEquals(version, turkish.version)
        assertEquals(english.date, turkish.date)
        assertEquals(english.groups.map { it.category to it.notes.size }, turkish.groups.map { it.category to it.notes.size })
    }
}
