package dev.clavent.tools.miniapp

import dev.clavent.brain.MiniEngine
import dev.clavent.mcp.Args
import dev.clavent.mcp.ToolContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Runs where the Blood library is built for this machine (native/beyin/build.sh). */
class MiniAppSourceTest {
    @get:Rule val folder = TemporaryFolder()

    private val nobody =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ) = false
        }

    @Before fun library() = assumeTrue(MiniEngine.available)

    private fun tried(
        source: String,
        vararg touches: String,
    ): String =
        runBlocking {
            File(folder.root, "a").mkdirs()
            File(folder.root, "a/app.mini").writeText(source)
            val args =
                buildJsonObject {
                    put("source", "a")
                    putJsonArray("touch") { touches.forEach { add(JsonPrimitive(it)) } }
                }
            MiniAppTryTool(folder.root).run(Args(args, setOf("source", "touch")), nobody).text
        }

    @Test fun theGuidesOwnExampleRuns() {
        val guide = runBlocking { MiniAppGuideTool().run(Args(buildJsonObject {}, emptySet()), nobody).text }
        val example = guide.substringAfter("\n\n").substringBefore("\n\nPage:")
        val page = tried(example, "Add", "Add", "New=Bread", "Bread")
        assertTrue(page, "** 2 glasses **" in page && "6 left" in page && "(x) Bread" in page && "( ) Milk" in page)
    }

    @Test fun aWrongLabelAndAMistakeAreExplained() {
        assertTrue("nothing to touch is called 'Yok'" in tried("function view() { text(1) }", "Yok"))
        val mistake = tried("function view() {\n text(yok)\n}")
        assertTrue(mistake, "satır 2: yok" in mistake)
    }

    @Test fun aSourceThatDoesNotOpenIsNotInstalled() {
        val file = folder.newFile("app.mini").apply { writeText("function view( { }") }
        assertTrue(miniSourceProblem(file).orEmpty().contains("does not open"))
        file.writeText("function view() { title('a') }")
        assertTrue(miniSourceProblem(file) == null)
    }
}
