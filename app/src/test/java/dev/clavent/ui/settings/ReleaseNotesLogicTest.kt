package dev.clavent.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.util.Locale

/** Stitch 39 (release notes): the pure parser/grouping behind the page, plus source and parity checks. */
class ReleaseNotesLogicTest {
    private val lines =
        listOf(
            "1.1.0|2026-12-13|security|Loop guard",
            "1.1.0|2026-12-13|new|Background agents",
            "1.1.0|2026-12-13|fixed|Phone tools error",
            "1.1.0|2026-12-13|new|Full-screen map",
            "1.0.9|2026-12-06|fixed|Older fix",
        )

    @Test fun `lines group by version and category in display order`() {
        val entries = parseReleaseNotes(lines)
        assertEquals(listOf("1.1.0", "1.0.9"), entries.map { it.version })
        assertEquals(LocalDate.of(2026, 12, 13), entries[0].date)
        assertEquals(
            listOf(ReleaseNoteCategory.NEW, ReleaseNoteCategory.FIXED, ReleaseNoteCategory.SECURITY),
            entries[0].groups.map { it.category },
        )
        assertEquals(listOf("Background agents", "Full-screen map"), entries[0].groups[0].notes)
        assertEquals(listOf("Phone tools error"), entries[0].groups[1].notes)
        assertEquals(listOf("Loop guard"), entries[0].groups[2].notes)
        assertEquals(listOf("Older fix"), entries[1].groups.single().notes)
    }

    @Test fun `malformed lines are skipped and a pipe inside the text is kept`() {
        val entries =
            parseReleaseNotes(
                listOf(
                    "",
                    "garbage",
                    "1.1.0|2026-12-13|new",
                    "1.1.0|2026-12-13|unknown|Nope",
                    "1.1.0|13-12-2026|new|Bad date",
                    "|2026-12-13|new|No version",
                    "1.1.0|2026-12-13|new|",
                    "1.1.0|2026-12-13|new|Kept | with pipe",
                    "1.1.0||fixed|No date",
                ),
            )
        assertEquals(1, entries.size)
        assertEquals(
            listOf("Kept | with pipe"),
            entries[0].groups.first { it.category == ReleaseNoteCategory.NEW }.notes,
        )
        assertEquals(listOf("No date"), entries[0].groups.first { it.category == ReleaseNoteCategory.FIXED }.notes)
    }

    @Test fun `an entry without a date keeps a null date`() {
        assertNull(parseReleaseNotes(listOf("1.1.0||new|Undated")).single().date)
    }

    @Test fun `installed base version drops the build hash suffix`() {
        assertEquals("1.1.0", installedBaseVersion("1.1.0-8596593"))
        assertEquals("1.1.0", installedBaseVersion("1.1.0"))
        assertEquals("2.0.0", installedBaseVersion(" 2.0.0-abc "))
    }

    @Test fun `the installed entry is found by base version or not at all`() {
        val entries = parseReleaseNotes(lines)
        assertEquals("1.1.0", releaseEntryForInstalled(entries, "1.1.0-8596593")?.version)
        assertNull(releaseEntryForInstalled(entries, "9.9.9-x"))
        assertNull(releaseEntryForInstalled(emptyList(), "1.1.0-x"))
    }

    @Test fun `release dates format long and short in the page locale`() {
        val date = LocalDate.of(2026, 12, 13)
        assertEquals("13 Aralık 2026", formatReleaseDate(date, Locale.forLanguageTag("tr")))
        assertEquals("13 Aralık", formatReleaseDateShort(date, Locale.forLanguageTag("tr")))
        assertEquals("13 December 2026", formatReleaseDate(date, Locale.ENGLISH))
        assertEquals("13 December", formatReleaseDateShort(date, Locale.ENGLISH))
    }

    @Test fun `page titles and pills are plain strings in both languages`() {
        val names =
            listOf(
                "release_notes_title",
                "release_notes_installed",
                "release_notes_latest",
                "release_notes_new",
                "release_notes_fixed",
                "release_notes_security",
                "release_notes_app_version",
            )
        listOf("values", "values-tr").forEach { d ->
            val xml =
                File("src/main/res/$d").listFiles()!!.filter { it.name.startsWith("strings_stitch") }
                    .joinToString { it.readText() }
            names.forEach { assertTrue("$d missing $it", xml.contains("name=\"$it\"")) }
        }
    }

    @Test fun `the bundled lines carry the same versions, dates and categories in both languages`() {
        fun items(dir: String): List<String> {
            val xml = File("src/main/res/$dir/strings_stitch_settings.xml").readText()
            val start = xml.indexOf("release_notes_lines")
            val block = xml.substring(start, xml.indexOf("</string-array>", start))
            return Regex("""<item>(.*?)</item>""").findAll(block).map { it.groupValues[1] }.toList()
        }

        val tr = items("values-tr")
        val en = items("values")
        assertEquals(en.size, tr.size)
        assertTrue(en.isNotEmpty())
        val skeleton = { line: String -> line.split("|", limit = 4).dropLast(1).joinToString("|") }
        assertEquals(en.map(skeleton), tr.map(skeleton))
        assertTrue(parseReleaseNotes(tr).isNotEmpty())
        assertTrue(parseReleaseNotes(en).isNotEmpty())
    }

    @Test fun `the page reads the bundled lines and the real build, and About links to it`() {
        val page = File("src/main/java/dev/clavent/ui/settings/ReleaseNotesPage.kt").readText()
        listOf(
            "R.array.release_notes_lines",
            "BuildConfig.VERSION_NAME",
            "parseReleaseNotes(",
            "ReleaseNotesView(",
        ).forEach { assertTrue("release notes page misses $it", page.contains(it)) }
        val about = File("src/main/java/dev/clavent/ui/settings/AboutPage.kt").readText()
        assertTrue(about.contains("SettingsPage.RELEASE_NOTES"))
        assertTrue(about.contains("R.string.release_notes_title"))
        val screen = File("src/main/java/dev/clavent/ui/SettingsScreen.kt").readText()
        assertTrue(screen.contains("SettingsPage.RELEASE_NOTES"))
        assertTrue(screen.contains("ReleaseNotesPage()"))
        val catalog = File("src/main/java/dev/clavent/ui/settings/SettingsCatalog.kt").readText()
        assertTrue(catalog.contains("RELEASE_NOTES(SettingsGroup.ABOUT, R.string.release_notes_title)"))
    }
}
