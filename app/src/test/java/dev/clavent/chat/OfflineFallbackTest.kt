package dev.clavent.chat

import dev.clavent.futures.FuturesSettingsTest
import dev.clavent.settings.AppSettings
import dev.clavent.sourceText
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * ADR-0071: Gemini Nano answers a plain chat text only when the phone is offline, the setting is
 * on, Nano is ready on the device and the turn is not a task turn. The ML Kit model sits behind
 * [NanoTextModel], so these tests drive a fake and never touch AICore.
 */
class OfflineFallbackTest {
    private class FakeNano(
        var available: Boolean = true,
        var reply: String? = "Merhaba",
        var delayMs: Long = 0,
    ) : NanoTextModel {
        var availableCalls = 0
        var generateCalls = 0

        override suspend fun isAvailable(): Boolean {
            availableCalls++
            return available
        }

        override suspend fun generate(prompt: String): String? {
            generateCalls++
            if (delayMs > 0) delay(delayMs)
            return reply
        }
    }

    private fun runner(
        nano: FakeNano,
        online: Boolean = false,
        settingOn: Boolean = true,
        timeoutMs: Long = 5_000,
    ) = OfflineFallbackRunner(
        nano = nano,
        networkAvailable = { online },
        settingOn = { settingOn },
        label = { LABEL },
        timeoutMs = timeoutMs,
    )

    @Test fun localClockAcceptsOnlyExactReadNamesAndNeverFallsThroughToANetwork() =
        runTest {
            val nano = FakeNano(reply = "DATE")
            val offline = runner(nano)
            assertNull(runner(nano, online = true).clockRead("today", false))
            assertNull(runner(nano, settingOn = false).clockRead("today", false))
            assertNull(offline.clockRead("today", true))
            assertEquals(0, nano.availableCalls)
            assertTrue(java.time.LocalDate.parse(offline.clockRead("today", false)!!) != null)
            nano.reply = "TIME"
            java.time.LocalTime.parse(offline.clockRead("time", false)!!)
            nano.reply = "TIME\nsms_send"
            assertNull(offline.clockRead("time", false))
            nano.available = false
            assertNull(offline.clockRead("time", false))
            assertEquals(3, nano.generateCalls)
        }

    @Test fun `decision table - only offline, ready, enabled and not a task turn uses Nano`() {
        // (networkAvailable, nanoAvailable, settingOn, isTaskTurn) -> expected.
        val table =
            listOf(
                arrayOf(true, true, true, false) to false,
                arrayOf(true, true, true, true) to false,
                arrayOf(true, true, false, false) to false,
                arrayOf(true, false, true, false) to false,
                arrayOf(false, true, true, false) to true,
                arrayOf(false, true, true, true) to false,
                arrayOf(false, true, false, false) to false,
                arrayOf(false, false, true, false) to false,
                arrayOf(false, false, false, true) to false,
            )
        table.forEach { (input, expected) ->
            val networkAvailable = input[0]
            val nanoAvailable = input[1]
            val settingOn = input[2]
            val isTaskTurn = input[3]
            assertEquals(
                "net=$networkAvailable nano=$nanoAvailable setting=$settingOn task=$isTaskTurn",
                expected,
                OfflineFallback.shouldUse(networkAvailable, nanoAvailable, settingOn, isTaskTurn),
            )
        }
    }

    @Test fun `a task turn never uses Nano`() {
        assertFalse(OfflineFallback.shouldUse(false, true, true, isTaskTurn = true))
    }

    @Test fun `the reply is marked with the on-device offline label`() {
        val marked = OfflineFallback.markedReply("On-device model · offline", "Merhaba")
        assertEquals("*On-device model · offline*\n\nMerhaba", marked)
        assertTrue(marked.startsWith("*On-device model · offline*"))
    }

    @Test fun `offline with Nano ready answers and marks the reply`() {
        runTest {
            val nano = FakeNano()
            val answer = runner(nano).tryAnswer("Merhaba, nasılsın?", isTaskTurn = false)
            assertEquals("*$LABEL*\n\nMerhaba", answer)
            assertEquals(1, nano.generateCalls)
        }
    }

    @Test fun `a task turn is never answered by Nano`() {
        runTest {
            val nano = FakeNano()
            assertNull(runner(nano).tryAnswer("Telefonda WhatsApp aç", isTaskTurn = true))
            assertEquals(0, nano.availableCalls)
            assertEquals(0, nano.generateCalls)
        }
    }

    @Test fun `online keeps the cloud route and never calls Nano`() {
        runTest {
            val nano = FakeNano()
            assertNull(runner(nano, online = true).tryAnswer("Merhaba", isTaskTurn = false))
            assertEquals(0, nano.generateCalls)
        }
    }

    @Test fun `the setting off keeps the old offline behaviour`() {
        runTest {
            val nano = FakeNano()
            assertNull(runner(nano, settingOn = false).tryAnswer("Merhaba", isTaskTurn = false))
            assertEquals(0, nano.availableCalls)
            assertEquals(0, nano.generateCalls)
        }
    }

    @Test fun `Nano not ready on the device keeps the old offline behaviour`() {
        runTest {
            val nano = FakeNano(available = false)
            assertNull(runner(nano).tryAnswer("Merhaba", isTaskTurn = false))
            assertEquals(0, nano.generateCalls)
        }
    }

    @Test fun `a blank or failed Nano reply falls back`() {
        runTest {
            assertNull(runner(FakeNano(reply = "  ")).tryAnswer("Merhaba", isTaskTurn = false))
            assertNull(runner(FakeNano(reply = null)).tryAnswer("Merhaba", isTaskTurn = false))
        }
    }

    @Test fun `a Nano generation past the timeout falls back`() {
        runTest {
            val nano = FakeNano(delayMs = 60_000)
            assertNull(runner(nano, timeoutMs = 50).tryAnswer("Merhaba", isTaskTurn = false))
            assertEquals(1, nano.generateCalls)
        }
    }

    @Test fun `the offline Nano setting defaults to on and persists`() {
        val prefs = FuturesSettingsTest.FakePrefs()
        assertTrue(AppSettings(prefs).offlineNanoFallback.value)
        AppSettings(prefs).setOfflineNanoFallback(false)
        assertFalse(AppSettings(prefs).offlineNanoFallback.value)
    }

    @Test fun `the dsh turn forwards the caller's text and previous reply unchanged`() {
        val source = sourceText("src/main/java/dev/clavent/chat/ChatSession.kt")
        assertTrue(source.contains("ChatTurnArgs(message, images, text, previousReply, picked, midTask)"))
        assertTrue(source.contains("args.text"))
        assertTrue(source.contains("args.previousReply"))
        val offline = File("src/main/java/dev/clavent/chat/ChatOfflineTurn.kt").readText()
        val helper =
            offline
                .substringAfter("suspend fun sendChatTurn(")
                .substringBefore("suspend fun offlineAnswer(")
        assertTrue(helper.contains("sink.sendDshTurn(args)"))
        assertFalse(offline.contains("lastOrNull"))
    }

    @Test fun `strings exist in both languages and the switch lives with the backup chain`() {
        val keys = listOf("nano_offline_label", "nano_offline_setting", "nano_offline_setting_desc")
        for (dir in listOf("values", "values-tr")) {
            val xml = File("src/main/res/$dir/strings_settings.xml").readText()
            keys.forEach { assertTrue("$dir/$it", xml.contains("name=\"$it\"")) }
        }
        val section = File("src/main/java/dev/clavent/ui/BackupModelsSection.kt").readText()
        assertTrue(section.contains("StitchSwitchRow("))
        assertTrue(section.contains("R.string.nano_offline_setting"))
        assertTrue(section.contains("offlineNanoFallback"))
        assertTrue(section.contains("setOfflineNanoFallback"))
    }

    private companion object {
        const val LABEL = "On-device model · offline"
    }
}
