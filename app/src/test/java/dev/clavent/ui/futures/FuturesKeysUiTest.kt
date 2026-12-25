package dev.clavent.ui.futures

import dev.clavent.futures.FuturesEnv
import dev.clavent.futures.KeyCheck
import dev.clavent.futures.KeyStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** H1: real and demo keys under their own headings, the Binance page button, and the new texts in both languages. */
class FuturesKeysUiTest {
    @Test fun binancePageShowsOnlyWhenThereIsSomethingToFix() {
        assertFalse(needsBinancePage(KeyStatus(KeyCheck.Ok)))
        assertTrue(needsBinancePage(KeyStatus(KeyCheck.Ok, ipRestricted = true)))
        assertTrue(needsBinancePage(KeyStatus(KeyCheck.FuturesDisabled)))
        assertTrue(needsBinancePage(KeyStatus(KeyCheck.WithdrawEnabled)))
        assertTrue(needsBinancePage(KeyStatus(KeyCheck.Invalid)))
    }

    @Test fun aRejectedKeySaysWhyFromBinancesCode() {
        assertEquals(dev.clavent.R.string.futures_key_bad_signature, keyCheckText(KeyStatus(KeyCheck.Invalid, rejectCode = -1022)))
        assertEquals(dev.clavent.R.string.futures_key_not_accepted, keyCheckText(KeyStatus(KeyCheck.Invalid, rejectCode = -2015)))
        assertEquals(dev.clavent.R.string.futures_key_not_accepted, keyCheckText(KeyStatus(KeyCheck.Invalid, rejectCode = -2008)))
        assertEquals(dev.clavent.R.string.futures_key_invalid, keyCheckText(KeyStatus(KeyCheck.Invalid)))
        assertEquals(dev.clavent.R.string.futures_key_ok, keyCheckText(KeyStatus(KeyCheck.Ok)))
    }

    @Test fun theCheckResultShowsUnderTheButtons() {
        val src = File("src/main/java/dev/clavent/ui/futures/FuturesSettingsSection.kt").readText()
        assertTrue(src.contains("KeyResultLine("))
    }

    @Test fun aSavedKeyCanBeDeletedAndReplaced() {
        val src = File("src/main/java/dev/clavent/ui/futures/FuturesSettingsSection.kt").readText()
        assertTrue(src.contains("settings.clearKey(env)"))
        assertTrue(src.contains("R.string.futures_key_delete"))
        assertTrue(src.contains("R.string.futures_key_replace_hint"))
    }

    @Test fun theSwitchSaysWhatItIsDoingAndNeverWaitsForever() {
        val src = File("src/main/java/dev/clavent/ui/futures/FuturesSettingsSection.kt").readText()
        assertTrue(src.contains("R.string.futures_switch_checking"))
        val gate = File("src/main/java/dev/clavent/ui/futures/ConfirmGate.kt").readText()
        assertTrue(gate.contains("withTimeoutOrNull"))
        assertEquals(-102, ConfirmGate.TIMEOUT)
    }

    @Test fun aSwitchStopSaysWhy() {
        assertEquals(dev.clavent.R.string.futures_confirm_timeout, confirmFailureText(ConfirmGate.TIMEOUT))
        assertEquals(dev.clavent.R.string.futures_confirm_unavailable, confirmFailureText(ConfirmGate.NO_ACTIVITY))
        assertEquals(dev.clavent.R.string.futures_confirm_unavailable, confirmFailureText(ConfirmGate.PROMPT_FAILED))
        assertEquals(dev.clavent.R.string.futures_confirm_no_lock, confirmFailureText(14))
        assertEquals(dev.clavent.R.string.futures_confirm_cancelled, confirmFailureText(10))
        assertEquals(dev.clavent.R.string.futures_confirm_cancelled, confirmFailureText(5))
        assertEquals(dev.clavent.R.string.futures_confirm_failed, confirmFailureText(7))
    }

    @Test fun eachEnvironmentOpensItsOwnApiManagementPage() {
        assertEquals("https://www.binance.com/en/my/settings/api-management", apiManagementUrl(FuturesEnv.REAL))
        assertEquals("https://demo.binance.com/en/my/settings/api-management", apiManagementUrl(FuturesEnv.DEMO))
    }

    @Test fun settingsShowRealPaperAndDemoUnderTheirOwnHeadings() {
        val src = File("src/main/java/dev/clavent/ui/futures/FuturesSettingsSection.kt").readText()
        assertTrue(src.contains("R.string.futures_group_paper"))
        assertTrue(src.contains("KeyEditor(FuturesEnv.REAL"))
        assertTrue(src.contains("KeyEditor(FuturesEnv.DEMO"))
        val switches = File("src/main/java/dev/clavent/ui/futures/AccountSwitches.kt").readText()
        assertTrue(switches.contains("settings.credentials(FuturesEnv.REAL)"))
        // Checking with no saved key says "No key" instead of offering the Binance page.
        assertTrue(src.contains("val creds = settings.credentials(env)"))
    }

    @Test fun newTextsExistInBothLanguages() {
        val names =
            listOf(
                "futures_group_paper", "futures_paper_desc", "futures_paper_today", "futures_demo_desc",
                "futures_demo_keys", "futures_key_ip_locked", "futures_open_binance",
                "futures_open_binance_hint", "futures_key_alert_title", "futures_key_alert_network", "futures_key_alert_invalid",
                "futures_key_alert_ip", "futures_key_alert_copy", "futures_key_alert_copied",
                "futures_status_real", "futures_status_demo", "futures_status_paper", "futures_key_bad_signature", "futures_key_not_accepted",
                "futures_secret_pem", "futures_secret_not_hmac", "futures_key_delete", "futures_key_delete_confirm",
                "futures_key_deleted", "futures_key_replace_hint", "futures_switch_checking", "futures_confirm_timeout",
                "futures_confirm_unavailable", "futures_confirm_no_lock", "futures_confirm_cancelled",
            )
        for (dir in listOf("values", "values-tr")) {
            val xml = File("src/main/res/$dir/strings.xml").readText()
            names.forEach { assertTrue("$dir/$it", xml.contains("name=\"$it\"")) }
        }
    }
}
