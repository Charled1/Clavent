package dev.clavent.tools.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceCommandsTest {
    @Test fun `radio switches map to svc commands`() {
        assertEquals("svc wifi enable", DeviceCommands.radio("wifi", true))
        assertEquals("svc bluetooth disable", DeviceCommands.radio("bluetooth", false))
        assertEquals("svc data enable", DeviceCommands.radio("mobile_data", true))
        assertEquals("cmd location set-location-enabled false", DeviceCommands.radio("location", false))
    }

    @Test fun `do not disturb modes map to cmd notification`() {
        assertEquals("cmd notification set_dnd off", DeviceCommands.dnd("off"))
        assertEquals("cmd notification set_dnd priority", DeviceCommands.dnd("priority"))
        assertEquals("cmd notification set_dnd alarms", DeviceCommands.dnd("alarms"))
        assertEquals("cmd notification set_dnd none", DeviceCommands.dnd("total_silence"))
    }

    @Test fun `brightness percent becomes 0-255 and auto sets the mode`() {
        assertEquals(listOf("settings put system screen_brightness_mode 0", "settings put system screen_brightness 128"), DeviceCommands.brightness(50))
        assertEquals(listOf("settings put system screen_brightness_mode 0", "settings put system screen_brightness 1"), DeviceCommands.brightness(0))
        assertEquals(listOf("settings put system screen_brightness_mode 1"), DeviceCommands.brightness(null))
    }

    @Test fun `volume percent maps onto the stream range`() {
        assertEquals(8, DeviceCommands.volumeIndex(50, 15))
        assertEquals(0, DeviceCommands.volumeIndex(0, 15))
        assertEquals(15, DeviceCommands.volumeIndex(100, 15))
        assertEquals(15, DeviceCommands.volumeIndex(250, 15))
    }

    @Test fun `force stop refuses this app and the system`() {
        assertNotNull(DeviceCommands.forceStopRefusal("dev.clavent", "dev.clavent"))
        assertNotNull(DeviceCommands.forceStopRefusal("com.android.systemui", "dev.clavent"))
        assertNotNull(DeviceCommands.forceStopRefusal("moe.shizuku.privileged.api", "dev.clavent"))
        assertNotNull(DeviceCommands.forceStopRefusal("bad pkg; reboot", "dev.clavent"))
        assertNull(DeviceCommands.forceStopRefusal("com.spotify.music", "dev.clavent"))
    }

    @Test fun `log tail keeps the last lines only`() {
        assertEquals("c\nd", DeviceCommands.tail("a\nb\nc\nd\n", 2))
    }
}
