package dev.clavent.ui.chat

import dev.clavent.MainActivity
import dev.clavent.futures.FuturesSettingsTest
import dev.clavent.settings.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Grid home is reachable again while the main thread stays the personal agent. */
class GridHomeBackTest {
    @Test fun `launch target follows the opening screen setting`() {
        assertEquals(
            MainActivity.LaunchTarget.PERSONAL_AGENT,
            MainActivity.launchTargetFor(AppSettings.LaunchScreen.PERSONAL_AGENT),
        )
        assertEquals(
            MainActivity.LaunchTarget.HOME,
            MainActivity.launchTargetFor(AppSettings.LaunchScreen.HOME),
        )
    }

    @Test fun `opening screen defaults to personal agent and persists`() {
        val prefs = FuturesSettingsTest.FakePrefs()
        val settings = AppSettings(prefs)
        assertEquals(AppSettings.LaunchScreen.PERSONAL_AGENT, settings.launchScreen.value)

        settings.setLaunchScreen(AppSettings.LaunchScreen.HOME)

        assertEquals(AppSettings.LaunchScreen.HOME, AppSettings(prefs).launchScreen.value)
    }

    @Test fun `new strings exist in english and turkish`() {
        val en = File("src/main/res/values/strings.xml").readText()
        val tr = File("src/main/res/values-tr/strings.xml").readText()
        assertTrue("thread_personal_agent en", "thread_personal_agent" in en && ">Personal agent<" in en)
        assertTrue("thread_personal_agent tr", "thread_personal_agent" in tr && ">Kişisel ajan<" in tr)
        assertTrue("thread_home en", "\"thread_home\">Home<" in en)
        assertTrue("thread_home tr", "\"thread_home\">Ana ekran<" in tr)
        assertTrue("settings_launch_screen en", "settings_launch_screen" in en && ">Opening screen<" in en)
        assertTrue("settings_launch_screen tr", "settings_launch_screen" in tr && ">Açılış ekranı<" in tr)
    }

    @Test fun `thread bar and drawer name the personal agent and keep the logo`() {
        val shell = File("src/main/java/dev/clavent/ui/chat/ThreadShell.kt").readText()
        assertTrue("R.string.thread_personal_agent" in shell)
        assertTrue("ic_clavent" in shell)
        assertTrue("the hidden drawer must not animate", "animate = open" in shell)
        assertTrue("thread_brand must not title the thread", "R.string.thread_brand" !in shell)
    }

    @Test fun `area links do not disappear when a conversation has no daily snapshot`() {
        val drawer = File("src/main/java/dev/clavent/ui/chat/ThreadShell.kt").readText().substringAfter("fun AreasDrawer(")
        for (destination in listOf("BUDGET", "FUTURES", "HEALTH", "SPORTS")) {
            assertTrue("navigate(Destination.$destination)" in drawer)
            assertTrue("Destination.$destination in areas" !in drawer)
        }
    }

    @Test fun `areas drawer lists home first and personal agent second`() {
        val shell = File("src/main/java/dev/clavent/ui/chat/ThreadShell.kt").readText()
        val home = shell.indexOf("R.string.thread_home")
        val agent = shell.indexOf("R.string.thread_personal_agent", startIndex = home.coerceAtLeast(0))
        assertTrue("drawer must contain the home link", home >= 0)
        assertTrue("home link must precede the personal agent link", agent > home)
        assertTrue("onHome callback must open the grid home", "onHome" in shell)
    }

    @Test fun `chat screen wires the drawer home link to a new chat`() {
        val chat = File("src/main/java/dev/clavent/ui/ChatScreen.kt").readText()
        val drawer = chat.substringAfter("AreasDrawer(").substringBefore("ChatDrawerContent(")
        assertTrue("ChatScreen must wire onHome to newChat()", "onHome" in drawer && "app.chat.newChat()" in drawer)
    }

    @Test fun `grid home offers a visible personal agent entry`() {
        val home =
            File("src/main/java/dev/clavent/ui/home/HomePage.kt").readText() +
                File("src/main/java/dev/clavent/ui/home/HomeScreen.kt").readText()
        assertTrue("grid home must offer the personal agent", "R.string.thread_personal_agent" in home)
        assertTrue("grid home entry must open the main thread", "app.chat.openMain()" in home)
    }

    @Test fun `main activity opens the grid home when the setting says so`() {
        val main = File("src/main/java/dev/clavent/MainActivity.kt").readText()
        assertTrue("MainActivity must read the launch screen setting", "launchScreen" in main)
        assertTrue("MainActivity must decide through launchTargetFor", "launchTargetFor" in main)
        assertTrue(
            "HOME must open a new chat (the grid home)",
            "LaunchTarget.HOME" in main && "app.chat.newChat()" in main,
        )
    }

    @Test fun `appearance settings offer the opening screen choice`() {
        val page = File("src/main/java/dev/clavent/ui/settings/AppearancePage.kt").readText()
        assertTrue("R.string.settings_launch_screen" in page)
        assertTrue("setLaunchScreen" in page)
    }
}
