package dev.clavent.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

/** E8: search lands on the row, the index stays true to the UI (spec 2026-11-28-settings-search-design). */
class SettingsSearchTest {
    private val catalog = File("src/main/java/dev/clavent/ui/settings/SettingsCatalog.kt").readText()
    private val index = catalog.substring(catalog.indexOf("val SETTINGS_ITEMS"), catalog.indexOf("val SETTINGS_ALIASES"))
    private val names = Regex("""R\.string\.(\w+)""").findAll(index).map { it.groupValues[1] }.toSet()

    private val strings: Map<String, String> =
        (
            File("src/main/res/values").listFiles()!!.toList() +
                File("../proactive/src/main/res/values").listFiles()!!.toList()
        )
            .filter { it.name.startsWith("strings") }.flatMap { f ->
                Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
                    .findAll(f.readText()).map { it.groupValues[1] to it.groupValues[2] }.toList()
            }.toMap()

    private val ui =
        (
            File("src/main/java/dev/clavent/ui/settings").listFiles()!!.filter { it.name != "SettingsCatalog.kt" } +
                File("src/main/java/dev/clavent/ui/gaps").listFiles()!! +
                File("src/main/java/dev/clavent/exam/ui").listFiles()!! +
                File("src/main/java/dev/clavent/support").listFiles()!! +
                listOf("SettingsScreen.kt", "AutomationScreen.kt", "DiagnosticsScreen.kt", "MemoryScreen.kt", "ModelPage.kt").map { File("src/main/java/dev/clavent/ui/$it") } +
                listOf("FuturesSettingsSection.kt", "AgentSettingCard.kt").map { File("src/main/java/dev/clavent/ui/futures/$it") }
        )
            .filter { it.isFile }.joinToString("\n") { it.readText() }

    @Test
    fun `every indexed setting is a plain string shown somewhere in the settings UI`() {
        // Page titles are shown by the Settings home from the SettingsPage enum itself.
        val pageTitles = Regex("""R\.string\.(\w+)""").findAll(catalog.substring(0, catalog.indexOf("val SETTINGS_ITEMS"))).map { it.groupValues[1] }.toSet()
        val bad =
            names.mapNotNull { n ->
                val text = strings[n]
                when {
                    text == null -> "$n missing"
                    text.contains("%") -> "$n formatted"
                    n !in pageTitles && !Regex("""R\.string\.$n\b""").containsMatchIn(ui) -> "$n not used"
                    else -> null
                }
            }
        assertTrue(bad.joinToString(), bad.isEmpty())
    }

    @Test
    fun `settings added in E1 to E7 are searchable`() {
        listOf("proactive_enabled", "proactive_watch_trends", "proactive_watch_earnings", "proactive_muted", "notify_group_task", "notify_group_other", "engine_repair")
            .forEach { assertTrue(it, it in names) }
    }

    @Test
    fun `every settings row kind carries the search anchor`() {
        listOf(
            "theme/Rows.kt" to listOf("SectionHeader", "SettingsRow", "SwitchRow"),
            "theme/CardParts.kt" to listOf("ActionRow", "StateRow", "ChoiceRow", "SliderRow"),
            "theme/Primitives.kt" to listOf("GroupRow"),
            "settings/NotificationKindRows.kt" to listOf("KindRow"),
        ).forEach { (file, rows) ->
            val src = File("src/main/java/dev/clavent/ui/$file").readText().replace("\r\n", "\n")
            rows.forEach { row ->
                val start = src.indexOf("fun $row(")
                assertTrue("$file has no $row", start >= 0)
                assertTrue("$file $row", src.substring(start).substringBefore("\n}\n").contains("searchAnchor("))
            }
        }
    }

    @Test
    fun `the page stack carries the search focus and drops it on the way back`() {
        val nav = SettingsNav()
        nav.open(SettingsPage.NOTIFICATIONS, focus = "Quiet hours")
        assertEquals("Quiet hours", nav.focus)
        nav.back()
        assertNull(nav.focus)
        nav.open(SettingsPage.PROACTIVE)
        assertNull(nav.focus)
    }

    @Test
    fun `no results has its own line in both languages`() {
        listOf("values", "values-tr").forEach { d ->
            val all =
                (
                    File("src/main/res/$d").listFiles()!!.toList() +
                        File("../proactive/src/main/res/$d").listFiles()!!.toList()
                ).filter { it.name.startsWith("strings") }.joinToString { it.readText() }
            assertTrue(d, all.contains("name=\"settings_search_none\""))
        }
        assertTrue(File("src/main/java/dev/clavent/ui/settings/LiveSettings.kt").readText().contains("R.string.settings_search_none"))
    }

    @Test
    fun `search folds Turkish diacritics so ascii and uppercase queries match`() {
        val tr = Locale.forLanguageTag("tr")
        val text: (Int) -> String = { id ->
            when (id) {
                SettingsPage.BUDGET.title -> "Bütçe"
                SettingsPage.SECURITY.title -> "Güvenlik ve onaylar"
                else -> ""
            }
        }
        val byAscii = searchSettings("butce", text, tr)
        assertTrue(byAscii.toString(), SearchHit(SettingsPage.BUDGET, null) in byAscii)
        val byUpper = searchSettings("BÜTÇE", text, tr)
        assertTrue(byUpper.toString(), SearchHit(SettingsPage.BUDGET, null) in byUpper)
        val security = searchSettings("guvenlik", text, tr)
        assertTrue(security.toString(), SearchHit(SettingsPage.SECURITY, null) in security)
        assertEquals("isik", foldSearchText("ISIK", tr))
        assertEquals("isik", foldSearchText("ışık", tr))
        assertEquals("isik", foldSearchText("IŞIK", tr))
        assertEquals("izin", foldSearchText("İZİN", tr))
        assertEquals("butce", foldSearchText("Bütçe", tr))
        assertEquals("guvenlik", foldSearchText("GÜVENLİK", tr))
    }
}
