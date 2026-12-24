package dev.clavent.ui.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Feedback (About > Feedback): the diagnostics text is capped, labelled and secret-free. */
class FeedbackLogicTest {
    private val labels =
        FeedbackLabels(
            app = "App",
            build = "Build",
            android = "Android",
            device = "Device",
            engine = "Engine",
            log = "Log",
        )

    private fun input(log: String) =
        FeedbackInput(
            appVersion = "1.1.0-abc1234",
            buildCode = 8,
            androidVersion = "16 (API 36)",
            deviceModel = "Xiaomi 14T Pro",
            engineStatus = "Active",
            diagLog = log,
        )

    @Test fun `the text carries version build android device and engine status`() {
        val text = buildFeedbackText(input("12-13 10:00:00 [engine] started"), labels)
        listOf("App: 1.1.0-abc1234", "Build: 8", "Android: 16 (API 36)", "Device: Xiaomi 14T Pro", "Engine: Active")
            .forEach { assertTrue("missing $it", text.contains(it)) }
        assertTrue(text.contains("[engine] started"))
    }

    @Test fun `only the last 50 log lines are included`() {
        val log = (0 until 60).joinToString("\n") { "line%02d".format(it) }
        val text = buildFeedbackText(input(log), labels)
        assertFalse(text.contains("line09"))
        assertTrue(text.contains("line10"))
        assertTrue(text.contains("line59"))
    }

    @Test fun `secrets in the log tail are redacted`() {
        val log =
            listOf(
                "12-13 10:00:00 [api] api_key=sk-proj-FAKEKEY1234567890 done",
                "12-13 10:00:01 [auth] password: hunter2fakevalue",
                "12-13 10:00:02 [api] Authorization Bearer FAKEBEARER123456 end",
                "12-13 10:00:03 [engine] started",
            ).joinToString("\n")
        val text = buildFeedbackText(input(log), labels)
        listOf("FAKEKEY", "hunter2fakevalue", "FAKEBEARER").forEach {
            assertFalse("secret leaked: $it", text.contains(it))
        }
        assertTrue(text.contains("[redacted:"))
        assertTrue(text.contains("started"))
    }
}
