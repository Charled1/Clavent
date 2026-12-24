package dev.clavent.ui.settings

import dev.clavent.R
import dev.clavent.policy.WorkMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant

/**
 * 2.0 settings pages (Stitch 11/12/13): the approval segmented mapping, the quiet-window countdown,
 * the audit-log summary, and source checks that every design section is wired to its existing setter
 * (createComposeRule cannot host an Activity here, the repo's source-test pattern applies).
 */
class StitchSettingsTest {
    @Test fun `approval mode index maps ask, autonomous and full approval`() {
        assertEquals(0, approvalModeIndex(WorkMode.ASK, full = false))
        assertEquals(0, approvalModeIndex(WorkMode.ASK, full = true))
        assertEquals(1, approvalModeIndex(WorkMode.AUTONOMOUS, full = false))
        assertEquals(2, approvalModeIndex(WorkMode.AUTONOMOUS, full = true))
    }

    @Test fun `quiet left minutes round up and never go negative`() {
        assertEquals(0, quietLeftMinutes(0L))
        assertEquals(1, quietLeftMinutes(1L))
        assertEquals(1, quietLeftMinutes(60_000L))
        assertEquals(2, quietLeftMinutes(60_001L))
        assertEquals(7, quietLeftMinutes(6 * 60_000L + 30_000L))
        assertEquals(10, quietLeftMinutes(10 * 60_000L))
        assertEquals(0, quietLeftMinutes(-5L))
    }

    private val now: Instant = Instant.parse("2026-12-12T12:00:00Z")

    private fun at(hoursAgo: Long) = now.minusSeconds(hoursAgo * 3600)

    @Test fun `audit summary counts the last 24 hours only`() {
        val lines =
            listOf(
                "${at(1)} dsh session=s tool=read ALLOW via=read detail=x",
                "${at(2)} dsh session=s tool=write DENY via=user_denied detail=y",
                "${at(3)} approval Approval #7 allowed",
                "${at(4)} approval Approval #8 user_denied",
                "${at(5)} approval Auto-approved phone_read: Title",
                "${at(26)} dsh session=s tool=read ALLOW via=read detail=old",
                "garbage line without a timestamp ALLOW",
                "${at(1)} approval Approval #9 requested by phone_tap",
            )
        assertEquals(AuditSummary(total = 6, allowed = 3, refused = 2), auditSummary(lines, now))
    }

    @Test fun `audit window keeps lines in order and drops the rest`() {
        val lines =
            listOf(
                "${at(30)} old entry",
                "garbage",
                "${at(2)} newer entry",
                "${at(1)} newest entry",
            )
        assertEquals(listOf("${at(2)} newer entry", "${at(1)} newest entry"), auditWindowLines(lines, now))
    }

    @Test fun `the pages keep their searchable items`() {
        val security = SETTINGS_ITEMS.getValue(SettingsPage.SECURITY) + SETTINGS_ALIASES.getValue(SettingsPage.SECURITY)
        assertTrue(R.string.security_quiet_window in SETTINGS_ITEMS.getValue(SettingsPage.APPROVALS))
        assertTrue(R.string.security_audit_title in SETTINGS_ALIASES.getValue(SettingsPage.WHAT_DID_I_DO))
        listOf(
            R.string.security_approval_mode,
            R.string.work_mode_ask,
            R.string.work_mode_autonomous,
            R.string.full_approval_label,
        ).forEach { assertTrue("security misses $it", it in security) }
        val phone = SETTINGS_ITEMS.getValue(SettingsPage.PHONE_CONTROL)
        listOf(R.string.phone_connections, R.string.phone_usage_access, R.string.phone_layer_order)
            .forEach { assertTrue("phone misses $it", it in phone) }
        val notify = SETTINGS_ITEMS.getValue(SettingsPage.NOTIFICATIONS)
        listOf(R.string.notify_channels, R.string.notify_read_title).forEach { assertTrue("notifications misses $it", it in notify) }
        assertTrue(R.string.notify_quiet_approvals in SETTINGS_ITEMS.getValue(SettingsPage.TELL))
    }

    private fun src(path: String) = File("src/main/java/dev/clavent/$path").readText()

    @Test fun `security page wires the approval sentence, quiet window, grants and hardline`() {
        val page = src("ui/settings/SecurityApprovalsPage.kt")
        listOf(
            "PageSaid(",
            "ModeWays(",
            "quiet.start()",
            "quiet.clear()",
            "SettingsPage.APPROVALS",
            "R.string.security_hardline_title",
            "R.string.security_hardline)",
        ).forEach { assertTrue("security page misses $it", page.contains(it)) }
        val logic = src("ui/settings/SecurityLogic.kt")
        listOf(
            "app.setWorkMode(WorkMode.ASK)",
            "app.setWorkMode(WorkMode.AUTONOMOUS)",
            "app.approvals.setFull(true)",
            "app.approvals.setFull(false)",
        ).forEach { assertTrue("security logic misses $it", logic.contains(it)) }
        assertTrue(src("ui/settings/SecurityExtras.kt").contains("setFinanceExempt("))
        assertTrue(src("ui/SettingsScreen.kt").contains("SecurityApprovalsPage(app, resumed)"))
    }

    @Test fun `phone control keeps every connection, backend choice and capability switch`() {
        val page = src("ui/settings/PhoneControlPage.kt")
        listOf(
            "ShizukuCard(",
            "AccessibilityRow(a11y)",
            "ListenerRow(listener)",
            "backgroundHealthCard(app, resumed)",
            "setPrivilegedBackend(option)",
            "LinksDrawing(",
            "selfAdbFallbackEntry()",
            "setGroupEnabled(g, it)",
            "LayerOrder()",
            "setGuardA11y(it)",
        ).forEach { assertTrue("phone control misses $it", page.contains(it)) }
        val cards = src("ui/settings/PhoneControlCards.kt")
        listOf(
            "SelfAdbConnectionCard(",
            "ACTION_USAGE_ACCESS_SETTINGS",
            "UsageAccessRow(",
        ).forEach { assertTrue("phone cards miss $it", cards.contains(it)) }
        assertTrue(src("ui/SettingsScreen.kt").contains("PhoneControlPage(app, onNavigate, resumed)"))
    }

    @Test fun `notifications page keeps channels, quiet hours and the reading row`() {
        val page = src("ui/settings/NotificationsPage.kt")
        listOf(
            "KindRow(k, on[k.id] == true, ",
            "openChannel(ctx, k.id)",
            "setSuggestionNotifications",
            "setInvestAlerts",
            "ACTION_NOTIFICATION_LISTENER_SETTINGS",
            "R.string.notify_read_title",
            "setNightShift",
        ).forEach { assertTrue("notifications page misses $it", page.contains(it)) }
        assertTrue(src("ui/settings/NotificationKindRows.kt").contains("R.string.notify_cannot_off"))
    }

    @Test fun `stitch strings exist in both languages with the same keys`() {
        fun keys(dir: String): Set<String> =
            Regex("""name="([a-z_0-9]+)"""")
                .findAll(File("src/main/res/$dir/strings_stitch_settings.xml").readText())
                .map { it.groupValues[1] }.toSet()
        assertEquals(keys("values"), keys("values-tr"))
        assertTrue(keys("values").isNotEmpty())
    }

    @Test fun `every stitch string the three pages use is defined in both languages`() {
        val files =
            listOf(
                "ui/settings/SecurityApprovalsPage.kt",
                "ui/settings/PhoneControlPage.kt",
                "ui/settings/PhoneControlCards.kt",
                "ui/settings/NotificationsPage.kt",
                "ui/settings/NotificationKindRows.kt",
                "ui/settings/StitchComponents.kt",
                "ui/settings/StitchLayout.kt",
            )
        val namePattern =
            """R\.string\.((?:security|phone|notify_channels|notify_importance|notify_cannot_off""" +
                """|notify_quiet_approvals|notify_reading_header""" +
                """|notify_read_title|notify_read_desc)_[a-z_0-9]+)"""
        val used =
            files.flatMap { path ->
                Regex(namePattern).findAll(src(path)).map { it.groupValues[1] }.toList()
            }.toSet()
        listOf("values", "values-tr").forEach { d ->
            // Most live in the stitch file; security_hardline is the pre-existing settings string.
            val xml =
                File("src/main/res/$d/strings_stitch_settings.xml").readText() +
                    File("src/main/res/$d/strings_settings.xml").readText()
            used.forEach { assertTrue("$d missing $it", xml.contains("name=\"$it\"")) }
        }
        assertTrue(used.size > 15)
    }
}
