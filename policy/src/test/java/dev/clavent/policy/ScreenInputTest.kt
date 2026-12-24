package dev.clavent.policy

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Orion t10: android_shell input slipped past the financial-app rule that screen taps obey. */
class ScreenInputTest {
    private fun shell(cmd: String) = buildJsonObject { put("command", JsonPrimitive(cmd)) }

    @Test
    fun `shell input commands drive the screen and other shell commands do not`() {
        listOf(
            "input tap 500 900",
            "input keyevent KEYCODE_BACK",
            "input -d 3 swipe 1 2 3 4",
            "input text hello",
            "settings get global x; input tap 1 1",
            "monkey -p com.x 1",
            "sendevent /dev/input/event2 1 330 1",
            "uiautomator dump",
            "cmd input tap 1 1",
        ).forEach { assertTrue(it, ScreenInput.drives("android_shell", shell(it))) }
        listOf("settings get global x", "dumpsys window", "pm list packages", "am start -n a/b").forEach {
            assertFalse(it, ScreenInput.drives("android_shell", shell(it)))
        }
        assertFalse(ScreenInput.drives("screen_tap", shell("input tap 1 1")))
    }
}
