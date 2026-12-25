package dev.clavent.quick

import dev.clavent.sourceText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class IconResourcesTest {
    private val res = File("src/main/res")

    @Test
    fun `no orange left in resources`() {
        val orange =
            res.walkTopDown()
                .filter { it.isFile && it.extension == "xml" }
                .filter { it.readText().contains("D97757", ignoreCase = true) }
                .map { it.relativeTo(res).path }
                .toList()
        assertTrue("orange still in $orange", orange.isEmpty())
    }

    @Test
    fun `launcher has its own monochrome layer`() {
        val adaptive = File(res, "mipmap-anydpi-v26/ic_launcher.xml").readText()
        assertTrue(Regex("<monochrome[^>]*@drawable/ic_launcher_monochrome").containsMatchIn(adaptive))
        assertTrue(File(res, "drawable/ic_launcher_monochrome.xml").isFile)
    }

    @Test fun claventResources() {
        assertTrue(File(res, "mipmap-anydpi-v26/ic_launcher_round.xml").isFile)
        val icon = File(res, "drawable/ic_stat_clavent.xml").readText()
        for (module in listOf("tools", "automation")) {
            assertEquals(icon, File("../$module/src/main/res/drawable/ic_stat_clavent.xml").readText())
        }
    }

    @Test fun allNotificationBuildersUseClavent() {
        val direct = "R.drawable.ic_stat_clavent"
        val injected = setOf("ProactiveNotifier.kt", "ApprovalCenter.kt", "NotifyUserTool.kt")
        val sources = File("..").listFiles().orEmpty().map { File(it, "src/main/java") }.filter { it.isDirectory }
        val builders = Regex("""\.setSmallIcon\(([^)]+)\)""")
        assertTrue(sources.isNotEmpty())
        for (file in sources.flatMap { it.walkTopDown().filter { f -> f.extension in setOf("kt", "java") }.toList() }) {
            val code = file.readText()
            builders.findAll(code).forEach {
                val arg = it.groupValues[1]
                val wired = file.name in injected && arg in setOf("iconRes", "android.iconRes")
                assertTrue(file.path, arg == direct || wired)
            }
        }
        val app = sourceText("src/main/java/dev/clavent/ClaventApp.kt")
        assertEquals(2, app.split("iconRes = $direct").size - 1)
        val registry = File("src/main/java/dev/clavent/mcp/ToolRegistry.kt").readText()
        assertTrue(registry.contains("iconRes = $direct"))
    }
}
