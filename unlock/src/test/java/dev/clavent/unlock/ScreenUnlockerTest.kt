package dev.clavent.unlock

import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.EmptyCoroutineContext

class ScreenUnlockerTest {
    private class FakeDevice(
        var locked: Boolean = true,
        var secure: Boolean = true,
        var bouncerAfterDismiss: Boolean = true,
        var bouncerAfterSwipe: Boolean = true,
        var shizuku: Boolean = true,
        var a11yTypes: Boolean = true,
        /** Whether typing the PIN actually unlocks (false = wrong PIN). */
        var pinWorks: Boolean = true,
    ) : UnlockDevice {
        val shell = mutableListOf<String>()
        val a11y = mutableListOf<String>()
        var wakes = 0
        var swipes = 0
        var releases = 0
        private var swiped = false
        private var dismissed = false

        override fun isLocked() = locked

        override fun isSecure() = secure

        override suspend fun wake() {
            wakes++
            delay(10)
        }

        // Nothing shows the PIN pad by itself: it needs a dismiss request or a swipe (HyperOS, 2026-11-29).
        override suspend fun awaitBouncer(timeoutMs: Long) =
            when {
                swiped -> bouncerAfterSwipe
                dismissed -> bouncerAfterDismiss
                else -> false
            }

        override suspend fun swipeUp(): Boolean {
            swipes++
            swiped = true
            if (!secure) locked = false
            return true
        }

        override fun shizukuReady() = shizuku

        override suspend fun shell(cmd: String): Boolean {
            shell += cmd
            if (cmd == "wm dismiss-keyguard") {
                dismissed = true
                if (!secure) locked = false
            }
            return true
        }

        override suspend fun typeA11y(pin: String): Boolean {
            if (!a11yTypes) return false
            a11y += pin
            if (pinWorks) locked = false
            return true
        }

        override suspend fun awaitUnlocked(timeoutMs: Long) = !locked

        override fun diagnostics() = "digits=10 plan=taps"

        override fun release() {
            releases++
        }
    }

    private class Run(
        val device: FakeDevice = FakeDevice(),
        var enabled: Boolean = true,
        var pin: String? = "1234",
    ) {
        val audit = mutableListOf<String>()
        var wrong = 0
        var unlocked = 0
        val unlocker =
            ScreenUnlocker(device, { enabled }, { pin }, {
                wrong++
                enabled = false
            }, { unlocked++ }, { audit += it })

        fun go() = runBlocking { unlocker.unlock() }
    }

    @Test fun `with shizuku the pin still goes through accessibility`() {
        // HyperOS logs every injected key event with its keycode (MiuiInputKeyEventLog, phone log 2026-11-29), so
        // `input text` would write the PIN to logcat. Shizuku only asks for the PIN pad.
        val r = Run()
        assertEquals(UnlockOutcome.UNLOCKED, r.go())
        assertEquals(listOf("wm dismiss-keyguard"), r.device.shell)
        assertEquals(listOf("1234"), r.device.a11y)
        assertEquals(1, r.unlocked)
        assertEquals(1, r.device.releases)
        assertTrue(r.audit.single().startsWith("screen_unlock ok method=a11y"))
    }

    @Test fun `the pin never reaches a shell command`() {
        val pin = "ab'c"
        listOf(FakeDevice(), FakeDevice(pinWorks = false), FakeDevice(a11yTypes = false), FakeDevice(bouncerAfterDismiss = false))
            .forEach { d ->
                Run(d, pin = pin).go()
                d.shell.forEach { assertFalse(it, it.contains(pin)) }
                assertFalse(d.shell.any { it.startsWith("input text") || it.startsWith("input keyevent") })
            }
    }

    @Test fun `no secure lock never types the pin`() {
        val r = Run(FakeDevice(secure = false))
        assertEquals(UnlockOutcome.UNLOCKED, r.go())
        assertEquals(listOf("wm dismiss-keyguard"), r.device.shell)
        assertTrue(r.device.a11y.isEmpty())
        assertTrue(r.audit.single().startsWith("screen_unlock ok method=none"))
    }

    @Test fun `no secure lock without shizuku is opened by one swipe`() {
        val r = Run(FakeDevice(secure = false, shizuku = false))
        assertEquals(UnlockOutcome.UNLOCKED, r.go())
        assertEquals(1, r.device.swipes)
        assertTrue(r.device.a11y.isEmpty())
    }

    @Test fun `falls back to accessibility without shizuku`() {
        val r = Run(FakeDevice(shizuku = false))
        assertEquals(UnlockOutcome.UNLOCKED, r.go())
        assertTrue(r.device.shell.isEmpty())
        assertEquals(1, r.device.swipes)
        assertEquals(listOf("1234"), r.device.a11y)
        assertTrue(r.audit.single().startsWith("screen_unlock ok method=a11y"))
    }

    @Test fun `swipes once when the bouncer does not appear`() {
        val r = Run(FakeDevice(bouncerAfterDismiss = false))
        assertEquals(UnlockOutcome.UNLOCKED, r.go())
        assertEquals(1, r.device.swipes)
        val none = Run(FakeDevice(bouncerAfterDismiss = false, bouncerAfterSwipe = false))
        assertEquals(UnlockOutcome.NOT_ATTEMPTED, none.go())
        assertEquals(1, none.device.swipes)
        assertEquals(listOf("wm dismiss-keyguard"), none.device.shell)
        assertTrue(none.audit.single().contains("reason=no_bouncer"))
    }

    @Test fun `wrong pin disables and does not retry`() {
        val r = Run(FakeDevice(pinWorks = false))
        assertEquals(UnlockOutcome.WRONG_PIN, r.go())
        assertEquals(1, r.wrong)
        assertEquals(1, r.device.a11y.size)
        assertEquals(UnlockOutcome.DISABLED, r.go())
        assertEquals(1, r.device.a11y.size)
        assertTrue(r.audit.first().contains("reason=wrong_pin"))
    }

    @Test fun `nothing typed is not a wrong pin`() {
        val r = Run(FakeDevice(a11yTypes = false))
        assertEquals(UnlockOutcome.NOT_ATTEMPTED, r.go())
        assertEquals(listOf("wm dismiss-keyguard"), r.device.shell)
        assertEquals(0, r.wrong)
        assertTrue(r.enabled)
        assertTrue(r.audit.single().contains("reason=no_input"))
    }

    @Test fun `disabled or missing pin does nothing`() {
        val off = Run(enabled = false)
        assertEquals(UnlockOutcome.DISABLED, off.go())
        assertEquals(0, off.device.wakes)
        val noPin = Run(pin = null)
        assertEquals(UnlockOutcome.DISABLED, noPin.go())
        assertEquals(0, noPin.device.wakes)
        val blank = Run(pin = " ")
        assertEquals(UnlockOutcome.DISABLED, blank.go())
    }

    @Test fun `already unlocked phone is not touched`() {
        val r = Run(FakeDevice(locked = false))
        assertEquals(UnlockOutcome.UNLOCKED, r.go())
        assertEquals(0, r.device.wakes)
        assertTrue(r.audit.isEmpty())
    }

    @Test fun `concurrent calls unlock once`() {
        val r = Run()
        val outcomes = runBlocking { (1..3).map { async { r.unlocker.unlock() } }.awaitAll() }
        assertTrue(outcomes.all { it == UnlockOutcome.UNLOCKED })
        assertEquals(1, r.device.wakes)
        assertEquals(1, r.device.a11y.size)
    }

    @Test fun `audit lines never contain the pin`() {
        val pin = "987654"
        listOf(FakeDevice(), FakeDevice(pinWorks = false), FakeDevice(shizuku = false), FakeDevice(shizuku = false, a11yTypes = false))
            .forEach { d ->
                val r = Run(d, pin = pin)
                r.go()
                r.audit.forEach { assertFalse(it, it.contains(pin)) }
            }
    }

    @Test fun `a device error is not an attempt and does not escape`() {
        val broken =
            object : UnlockDevice by FakeDevice() {
                var released = 0

                override suspend fun wake(): Unit = throw IllegalStateException("wake lock refused")

                override fun release() {
                    released++
                }
            }
        val audit = mutableListOf<String>()
        var wrong = 0
        val u = ScreenUnlocker(broken, { true }, { "1234" }, { wrong++ }, {}, { audit += it })
        assertEquals(UnlockOutcome.NOT_ATTEMPTED, runBlocking { u.unlock() })
        assertEquals(0, wrong)
        assertEquals(1, broken.released)
        assertEquals(listOf("screen_unlock failed reason=error detail=IllegalStateException; digits=10 plan=taps"), audit)
    }

    @Test fun `a failure says which steps ran and what the lock screen looked like`() {
        val r = Run(FakeDevice(a11yTypes = false))
        r.go()
        val line = r.audit.single()
        assertTrue(line, line.startsWith("screen_unlock failed reason=no_input detail="))
        assertTrue(line, line.contains("shizuku=true") && line.contains("dismiss=true") && line.contains("bouncer=true"))
        assertTrue(line, line.contains("digits=10 plan=taps"))
        assertFalse(line, line.contains("1234"))
        assertEquals("5|failed|no_input|" + line.substringAfter("detail="), unlockStatus(line, 5))
    }

    @Test fun `audit lines become the settings status`() {
        assertEquals("5|ok|shizuku", unlockStatus("screen_unlock ok method=shizuku", 5))
        assertEquals("5|failed|wrong_pin", unlockStatus("screen_unlock failed reason=wrong_pin", 5))
        assertEquals(null, unlockStatus("screen_relock ok method=a11y", 5))
    }

    @Test fun `isAgentCall needs a chat turn or task grant`() {
        assertFalse(isAgentCall(EmptyCoroutineContext))
        assertTrue(isAgentCall(TaskCalls.ChatTurn(1)))
        assertTrue(isAgentCall(TaskCalls.Grant("t", emptySet())))
    }
}
