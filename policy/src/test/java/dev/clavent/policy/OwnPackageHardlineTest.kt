package dev.clavent.policy

import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Rename prep: the own-package hardline follows the injected applicationId, never a literal. */
class OwnPackageHardlineTest {
    private var previous: String? = null

    @Before fun setOwnPackage() {
        previous = Hardline.ownPackage
        Hardline.ownPackage = "dev.clavent"
    }

    @After fun restoreOwnPackage() {
        Hardline.ownPackage = previous
    }

    @Test fun `the injected applicationId and its suffix variants are refused`() {
        listOf(
            "am force-stop dev.clavent",
            "am force-stop dev.clavent.forge",
            "am force-stop dev.clavent.debug",
            "cat /data/user/0/dev.clavent/shared_prefs/secrets.xml",
            "run-as dev.clavent cat files/x",
        ).forEach { assertNotNull(it, Hardline.blockedShell(it)) }
    }

    @Test fun `the pre-rename applicationId stays refused`() {
        listOf(
            "am force-stop dev.clavent",
            "am force-stop dev.clavent.forge",
            "cat /data/user/0/dev.clavent/shared_prefs/secrets.xml",
        ).forEach { assertNotNull(it, Hardline.blockedShell(it)) }
    }

    @Test fun `ordinary commands still pass and other rules still fire`() {
        assertNull(Hardline.blockedShell("dumpsys battery"))
        assertNull(Hardline.blockedShell("ls /sdcard/Download"))
        assertNotNull(Hardline.blockedShell("reboot"))
        assertNotNull(Hardline.blockedShell("pm uninstall com.whatsapp"))
    }

    @Test fun `an unset own package refuses fail-closed`() {
        Hardline.ownPackage = null
        assertNotNull(Hardline.blockedShell("ls /sdcard/Download"))
        assertNotNull(Hardline.blockedShell("am force-stop dev.clavent"))
        Hardline.ownPackage = "  "
        assertNotNull(Hardline.blockedShell("dumpsys battery"))
    }

    @Test fun `the refusal names the own package rule`() {
        assertTrue(Hardline.blockedShell("am force-stop dev.clavent")!!.contains("own package"))
    }
}
