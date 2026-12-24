package dev.clavent.navpaths

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** E9: the saved-routes list shows each route's state and lets the user activate or suspend it. */
class RouteStateUiTest {
    @Test
    fun `the list shows the state and offers activate or suspend`() {
        val src = File("src/main/java/dev/clavent/ui/settings/NavPathsDialog.kt").readText()
        listOf("RouteState.SUSPENDED", "nav.setState(", "R.string.nav_activate", "R.string.nav_suspend", "R.string.nav_state_trial")
            .forEach { assertTrue(it, src.contains(it)) }
    }

    @Test
    fun `state strings exist in both languages`() {
        val keys = listOf("nav_state_trial", "nav_state_active", "nav_state_suspended", "nav_activate", "nav_suspend")
        listOf("values", "values-tr").forEach { d ->
            val all = File("src/main/res/$d").listFiles()!!.filter { it.name.startsWith("strings") }.joinToString { it.readText() }
            keys.forEach { assertTrue("$d: $it", all.contains("name=\"$it\"")) }
        }
    }
}
