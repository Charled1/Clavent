package dev.clavent.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The built-in browser says what it is: no line of ours hands a site another browser's name. */
class BrowserAgentTest {
    @Test
    fun noCodePretendsToBeAnotherBrowser() {
        val sources = File("..").listFiles().orEmpty().map { File(it, "src/main/java") }.filter { it.isDirectory }.flatMap { dir -> dir.walkTopDown().filter { it.extension == "kt" } }
        assertTrue(sources.size > 200)
        val made = Regex("""userAgentString\s*=|Chrome/\d""")
        assertEquals(emptyList<String>(), sources.filter { made.containsMatchIn(it.readText()) }.map { it.name })
    }
}
