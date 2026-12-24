package dev.clavent.tools.screen

import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ImageOcrToolTest {
    @get:Rule val tmp = TemporaryFolder()

    private val uploads by lazy { tmp.newFolder("uploads") }
    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ) = true
        }
    private val tool by lazy {
        ImageOcrTool({ listOf(uploads) }, { emptyMap() }) { listOf(OcrLine("MIGROS", 100, 50), OcrLine("TOPLAM 270,00", 100, 400)) }
    }

    private fun call(path: String) =
        runBlocking {
            tool.execute(
                Json.parseToJsonElement("""{"path":${Json.encodeToString(String.serializer(), path)}}""").jsonObject,
                ctx,
            )
        }

    @Test fun wrapsTextInUntrusted() {
        val f = File(uploads, "fis.jpg").apply { writeText("x") }
        val text = call(f.path).text
        assertTrue(text, text.startsWith("<untrusted source=\"image\">"))
        assertTrue(text.contains("TOPLAM 270,00"))
    }

    @Test fun riskIsRead() = assertEquals(Risk.READ, tool.risk)

    @Test(expected = ToolArgumentException::class)
    fun outsidePathThrowsArgumentError() {
        val outside = tmp.newFile("x.jpg")
        call(outside.path)
    }
}
