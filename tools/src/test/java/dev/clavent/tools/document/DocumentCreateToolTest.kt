package dev.clavent.tools.document

import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import dev.clavent.tools.files.FileRules
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * `document_create` end to end on the JVM: XLSX/DOCX bytes land in Download/Clavent like doc_create.
 * PDF execution stays thin ([PdfDocumentRenderer]); its layout is covered by PdfLayoutTest.
 */
class DocumentCreateToolTest {
    private val root: File = Files.createTempDirectory("document-tool").toFile()
    private val rules = FileRules(root)
    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ): Boolean = true
        }

    private fun tool(granted: Boolean = true): DocumentCreateTool {
        return DocumentCreateTool(lazyOf(rules)) { granted }
    }

    private fun tableBlock(): JsonObject {
        return buildJsonObject {
            put("type", "table")
            put("headers", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("Ürün")) })
            put(
                "rows",
                buildJsonArray {
                    add(buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("Kalem")) })
                },
            )
        }
    }

    private fun execute(
        tool: DocumentCreateTool,
        args: JsonObject,
    ) = runBlocking { tool.execute(args, ctx) }

    @Test fun `metadata is WRITE in the files group and points at the bundled skill`() {
        val tool = tool()
        assertEquals("document_create", tool.name)
        assertEquals(Risk.WRITE, tool.risk)
        assertEquals("files", tool.group)
        assertTrue(tool.description.contains("belge-olusturucu"))
        assertTrue(tool.description.contains("Policy:"))
    }

    @Test fun `xlsx writes into Download Orion and verifies`() {
        val result =
            execute(
                tool(),
                buildJsonObject {
                    put("format", "xlsx")
                    put("title", "Test")
                    put("blocks", buildJsonArray { add(tableBlock()) })
                },
            )
        assertEquals(Effect.CHANGED, result.effect)
        val written = File(root, "Download/Clavent").listFiles().orEmpty().single { it.name.endsWith(".xlsx") }
        assertTrue(written.isFile && written.length() > 0)
        assertTrue(result.text.contains("/sdcard/Download/Clavent/"))
    }

    @Test fun `explicit output is honoured under shared storage`() {
        val result =
            execute(
                tool(),
                buildJsonObject {
                    put("format", "docx")
                    put("blocks", buildJsonArray { add(tableBlock()) })
                    put("output", "Download/Clavent/rapor.docx")
                },
            )
        assertEquals(Effect.CHANGED, result.effect)
        assertTrue(File(root, "Download/Clavent/rapor.docx").isFile)
    }

    @Test fun `mismatched output extension fails without writing`() {
        val result =
            execute(
                tool(),
                buildJsonObject {
                    put("format", "xlsx")
                    put("blocks", buildJsonArray { add(tableBlock()) })
                    put("output", "Download/Clavent/rapor.pdf")
                },
            )
        assertEquals(Effect.FAILED, result.effect)
        assertTrue(result.text.contains(".xlsx"))
        assertTrue(!File(root, "Download/Clavent/rapor.pdf").exists())
    }

    @Test fun `invalid blocks throw a clear argument error`() {
        assertThrows(ToolArgumentException::class.java) {
            execute(
                tool(),
                buildJsonObject {
                    put("format", "pdf")
                    put("blocks", buildJsonArray {})
                },
            )
        }
    }

    @Test fun `without storage permission nothing is written`() {
        val result =
            execute(
                tool(granted = false),
                buildJsonObject {
                    put("format", "xlsx")
                    put("blocks", buildJsonArray { add(tableBlock()) })
                },
            )
        assertEquals(Effect.NEEDS_USER, result.effect)
    }
}
