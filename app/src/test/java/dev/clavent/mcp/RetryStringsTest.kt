package dev.clavent.mcp

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RetryStringsTest {
    @Test
    fun `retry card strings exist in tr and en`() {
        for (dir in listOf("values", "values-tr")) {
            val xml = File("src/main/res/$dir/strings.xml").readText()
            for (name in listOf("retry_unknown_title", "retry_unknown_detail")) {
                assertTrue("$dir/$name", xml.contains("name=\"$name\""))
            }
        }
    }
}
