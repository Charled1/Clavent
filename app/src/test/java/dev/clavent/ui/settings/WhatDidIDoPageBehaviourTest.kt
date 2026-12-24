package dev.clavent.ui.settings

import dev.clavent.R
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.localizedContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * "Ne yaptım?" page behaviour (replaces the old source-text scans): the page reads the audit log
 * from the app's files dir and renders its parsed actions grouped by hour, the page is registered
 * in the settings catalog, and every page string resolves in both languages.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = dev.clavent.ui.ScreenshotTestApplication::class,
    qualifiers = "w390dp-h844dp",
)
class WhatDidIDoPageBehaviourTest {
    private val harness = ComposeRenderHarness()

    @After fun tearDown() = harness.dispose()

    @Test fun `the page reads the audit log and shows the parsed action`() {
        // An hour ago, but never before local midnight: the page shows today's actions only.
        val midnight = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant()
        val at = maxOf(Instant.now().minusSeconds(3_600), midnight.plusSeconds(1))
        val stamp =
            at
                .atZone(ZoneId.of("UTC"))
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT))
        val appContext: android.content.Context = org.robolectric.RuntimeEnvironment.getApplication()
        val logDir = File(appContext.filesDir, "logs").apply { mkdirs() }
        File(logDir, "audit.log").writeText(
            "$stamp dsh session=s1 tool=mcp__phone__sms_send ALLOW via=user detail=Send SMS to Ayse\n",
        )
        val shown = harness.render { WhatDidIDoPage(0) }
        harness.assertTextShown(shown, "Send SMS to Ayse")
        val context: android.content.Context = org.robolectric.RuntimeEnvironment.getApplication()
        harness.assertTextShown(shown, context.getString(R.string.what_did_i_do_today))
        val hourStart =
            at.atZone(ZoneId.systemDefault()).toLocalDateTime()
                .withMinute(0).withSecond(0)
        val expectedHour = formatWhatDidIHour(hourStart)
        harness.assertTextShown(shown, expectedHour)
    }

    @Test fun `the page is registered in the settings catalog in the notebook`() {
        val page = SettingsPage.WHAT_DID_I_DO
        assertEquals(SettingsGroup.NOTES, page.group)
        assertEquals(R.string.what_did_i_do_title, page.title)
    }

    @Test fun `every page string resolves in both languages with different words`() {
        val en = localizedContext(Locale.ENGLISH)
        val tr = localizedContext(Locale("tr"))
        PAGE_STRING_NAMES.forEach { name ->
            val (e, t) = resolveBoth(en, tr, name)
            assertTrue("blank en text for $name", e.isNotBlank())
            assertTrue("blank tr text for $name", t.isNotBlank())
            // "Hardline" is the same word in both languages; every other string must differ.
            if (name !in SAME_IN_BOTH_LANGUAGES) assertTrue("tr falls back to en for $name", t != e)
        }
    }

    /** Strings resolve via R.string, plurals via R.plurals (e.g. the undo count). */
    private fun resolveBoth(
        en: android.content.Context,
        tr: android.content.Context,
        name: String,
    ): Pair<String, String> {
        val pluralId =
            runCatching { R.plurals::class.java.getField(name).getInt(null) }.getOrNull()
        return if (pluralId != null) {
            en.resources.getQuantityString(pluralId, 2, 2, 2) to tr.resources.getQuantityString(pluralId, 2, 2, 2)
        } else {
            val id = R.string::class.java.getField(name).getInt(null)
            en.getString(id) to tr.getString(id)
        }
    }

    private companion object {
        val SAME_IN_BOTH_LANGUAGES = setOf("what_did_i_do_via_hardline")

        val PAGE_STRING_NAMES =
            listOf(
                "what_did_i_do_title",
                "what_did_i_do_subtitle",
                "what_did_i_do_today",
                "what_did_i_do_outward",
                "what_did_i_do_money",
                "what_did_i_do_screen",
                "what_did_i_do_allowed",
                "what_did_i_do_refused",
                "what_did_i_do_info",
                "what_did_i_do_empty",
                "what_did_i_do_via_user",
                "what_did_i_do_via_user_denied",
                "what_did_i_do_via_task",
                "what_did_i_do_via_silent",
                "what_did_i_do_via_hardline",
                "what_did_i_do_via_owner",
                "what_did_i_do_via_timeout",
                "what_did_i_do_via_cancelled",
                "what_did_i_do_via_error",
                "what_did_i_do_via_grant",
                "what_did_i_do_via_auto",
                "what_did_i_do_undo_title",
                "what_did_i_do_undo_subtitle",
                "what_did_i_do_undo_button",
                "what_did_i_do_undo_count",
                "what_did_i_do_undo_confirm_title",
                "what_did_i_do_undo_confirm_body",
                "what_did_i_do_undone",
                "what_did_i_do_undo_failed",
                "what_did_i_do_undo_summary",
                "what_did_i_do_block_message",
                "what_did_i_do_block_money",
                "what_did_i_do_block_none",
            )
    }
}
