package dev.clavent.ui.home

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 2.0 stitch: both destinations stay wired into navigation. */
class TodayAppsWiringTest {
    private fun src(path: String) = File(path).readText()

    @Test fun destinationsAndBranchesExist() {
        val dest = src("src/main/java/dev/clavent/ui/nav/Destination.kt")
        assertTrue("TODAY" in dest && "APPS" in dest)
        val main = src("src/main/java/dev/clavent/MainActivity.kt")
        assertTrue("Bugün is the home page now", "Destination.CHAT, Destination.TODAY ->" in main)
        assertTrue("Destination.APPS ->" in main)
        assertTrue("R.string.today_title" in main && "R.string.apps_title" in main)
    }

    @Test fun appsReadsTheMiniAppStoreWithoutMutatingIt() {
        val screen = src("src/main/java/dev/clavent/ui/home/AppsScreen.kt")
        assertTrue("MiniAppStore(" in screen)
        assertTrue(".listing()" in screen)
        // Display + chat only: no direct installer calls that would bypass the approval policy.
        assertTrue("installer" !in screen)
        assertTrue(".delete(" !in screen)
        assertTrue(".rollback(" !in screen)
    }
}
