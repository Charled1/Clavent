package dev.clavent.ui.settings

import dev.clavent.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class SettingsCatalogTest {
    private val tr = Locale.forLanguageTag("tr")

    @Test fun `the home shows eight subjects, each called like the page it opens`() {
        assertEquals(listOf("MODEL", "ASK", "LOOK", "TELL", "TALK", "LINKS", "APP", "ABOUT"), HOME_SUBJECTS.map { it.name })
        HOME_SUBJECTS.forEach { assertEquals(it.title, it.mainPage().title) }
        SettingsGroup.entries.forEach { g -> assertTrue("$g has no page", SettingsPage.entries.any { it.group == g }) }
    }

    @Test fun `what the helper did is no setting`() {
        assertEquals(SettingsPage.NOTEBOOK, SettingsGroup.NOTES.mainPage())
        listOf(SettingsPage.MEMORY, SettingsPage.GAPS, SettingsPage.USAGE, SettingsPage.WHAT_DID_I_DO).forEach { assertEquals(SettingsGroup.NOTES, it.group) }
    }

    @Test fun `decision model has its own page behind the model`() {
        assertEquals(SettingsGroup.MODEL, SettingsPage.DECISION.group)
        assertTrue(R.string.decision_title !in SETTINGS_ITEMS[SettingsPage.MODELS].orEmpty())
        assertEquals(SettingsGroup.ASK, SettingsPage.SECURITY.group)
        assertEquals(SettingsGroup.TELL, SettingsPage.NOTIFICATIONS.group)
        assertEquals(SettingsGroup.LINKS, SettingsPage.PHONE_CONTROL.group)
    }

    @Test fun `a row inside a part stands on that part's page`() {
        SETTINGS_PART_ITEMS.forEach { (item, part) -> assertTrue("$part misses its row", item in SETTINGS_ITEMS[part.page].orEmpty()) }
    }

    /** Old accordion section (title string) → the page that now holds it. */
    private val legacy =
        mapOf(
            R.string.settings_assistant to SettingsPage.CONVERSATION,
            R.string.futures_settings to SettingsPage.FUTURES,
            R.string.settings_chat to SettingsPage.SECURITY,
            R.string.settings_model_services to SettingsPage.MODELS,
            R.string.settings_usage to SettingsPage.USAGE,
            R.string.set_capabilities to SettingsPage.PHONE_CONTROL,
            R.string.set_permissions to SettingsPage.PHONE_CONTROL,
            R.string.set_background to SettingsPage.PHONE_CONTROL,
            R.string.set_entry to SettingsPage.TELL,
            R.string.set_appearance to SettingsPage.APPEARANCE,
            R.string.settings_advanced to SettingsPage.DIAGNOSTICS,
            R.string.set_security to SettingsPage.SECURITY,
            R.string.set_about to SettingsPage.ABOUT,
            R.string.nav_memory to SettingsPage.MEMORY,
        )

    @Test fun `every legacy section has a home`() {
        legacy.forEach { (title, page) ->
            assertTrue("$page does not hold legacy section $title", page.title == title || title in SETTINGS_ITEMS[page].orEmpty() || title in SETTINGS_ALIASES[page].orEmpty())
        }
    }

    private val texts =
        mapOf(
            R.string.perm_a11y to "Erişilebilirlik hizmeti",
            R.string.set_permissions to "Telefon izinleri",
            R.string.settings_page_phone_control to "Telefon kontrolü",
            R.string.page_all_links to "Bütün bağlantılar",
            R.string.settings_privileged_backend to "Ayrıcalıklı kabuk bağlantısı",
            R.string.settings_privileged_backend_shizuku to "Shizuku",
            R.string.settings_privileged_backend_self_adb to "Kendi ADB bağlantısı",
            R.string.settings_privileged_backend_both to "İkisi de (Shizuku öncelikli)",
        )

    private fun text(id: Int) = texts[id].orEmpty()

    @Test fun `search finds item inside sub page`() {
        val hits = searchSettings("erişil", ::text, tr)
        assertTrue(hits.toString(), SearchHit(SettingsPage.PHONE_CONTROL, R.string.perm_a11y) in hits)
    }

    @Test fun `search finds page title`() {
        assertEquals(SearchHit(SettingsPage.PHONE_CONTROL, null), searchSettings("bütün", ::text, tr).first())
        assertEquals("its old name still finds it", SettingsPage.PHONE_CONTROL, searchSettings("kontrol", ::text, tr).first().page)
    }

    @Test fun `search is locale aware for Turkish dotted i`() {
        val hits = searchSettings("İZİN", ::text, tr)
        assertTrue(hits.toString(), SearchHit(SettingsPage.PHONE_CONTROL, R.string.set_permissions) in hits)
    }

    @Test fun `blank query returns empty`() {
        assertEquals(emptyList<SearchHit>(), searchSettings("  ", ::text, tr))
    }

    @Test fun `hiding amounts lives on its own budget page and search finds it`() {
        assertEquals(SettingsGroup.AREAS, SettingsPage.BUDGET.group)
        assertTrue(R.string.mm_hide_title in SETTINGS_ITEMS[SettingsPage.BUDGET].orEmpty())
    }

    @Test fun `backup page lives with apps and other and is searchable`() {
        assertEquals(SettingsGroup.APP, SettingsPage.BACKUP.group)
        assertEquals(R.string.backup_page_title, SettingsPage.BACKUP.title)
        val hits = searchSettings("yedek", { id -> if (id == R.string.backup_page_title) "Yedek" else "" }, tr)
        assertTrue(hits.toString(), SearchHit(SettingsPage.BACKUP, null) in hits)
    }

    @Test fun `search finds the privileged backend by ADB and by Shizuku`() {
        val byAdb = searchSettings("ADB", ::text, tr)
        assertTrue(
            byAdb.toString(),
            SearchHit(SettingsPage.PHONE_CONTROL, R.string.settings_privileged_backend_self_adb) in byAdb,
        )
        val byShizuku = searchSettings("shizuku", ::text, tr)
        assertTrue(
            byShizuku.toString(),
            SearchHit(SettingsPage.PHONE_CONTROL, R.string.settings_privileged_backend_shizuku) in byShizuku,
        )
        assertTrue(
            byShizuku.toString(),
            SearchHit(SettingsPage.PHONE_CONTROL, R.string.settings_privileged_backend_both) in byShizuku,
        )
    }

    @Test fun `voice settings live on the conversation page`() {
        val talk = SETTINGS_ITEMS[SettingsPage.CONVERSATION].orEmpty()
        listOf(R.string.set_speak, R.string.voice_silence_send, R.string.voice_hands_free).forEach {
            assertTrue("conversation page misses voice item $it", it in talk)
        }
    }

    @Test fun `triggers page keeps the automation name searchable`() {
        assertEquals(R.string.settings_page_triggers, SettingsPage.AUTOMATION.title)
        assertTrue(R.string.tab_automation in SETTINGS_ALIASES[SettingsPage.AUTOMATION].orEmpty())
    }

    @Test fun `agent limits live under security approvals and are searchable`() {
        assertEquals(SettingsGroup.ASK, SettingsPage.AGENT_LIMITS.group)
        assertEquals(R.string.agent_limits_title, SettingsPage.AGENT_LIMITS.title)
        val items = SETTINGS_ITEMS[SettingsPage.AGENT_LIMITS].orEmpty()
        listOf(
            R.string.agent_limit_phone_turn,
            R.string.agent_limit_read_turn,
            R.string.agent_limit_write_turn,
            R.string.agent_limit_outward_turn,
            R.string.agent_limit_phone_window,
            R.string.agent_limit_loop_timeout,
            R.string.agent_limit_browser_idle,
        ).forEach { assertTrue("agent limits page misses item $it", it in items) }

        fun title(id: Int) =
            when (id) {
                R.string.agent_limits_title -> "Ajan sınırları"
                R.string.agent_limit_phone_turn -> "Turda aynı telefon aracı"
                else -> ""
            }

        val byTitle = searchSettings("ajan sinirlari", ::title, tr)
        assertTrue(byTitle.toString(), SearchHit(SettingsPage.AGENT_LIMITS, null) in byTitle)
        val byItem = searchSettings("telefon araci", ::title, tr)
        assertTrue(byItem.toString(), SearchHit(SettingsPage.AGENT_LIMITS, R.string.agent_limit_phone_turn) in byItem)
    }
}
