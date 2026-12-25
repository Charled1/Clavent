package dev.clavent.tools.media

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import dev.clavent.media.ArchiveEntryData
import dev.clavent.media.DiffApplyData
import dev.clavent.media.DiffTargetData
import dev.clavent.media.ForgeException
import dev.clavent.media.ForgeOps
import dev.clavent.tools.files.FileRules
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Host-side contract of the forge media tools (ADR-0056 P1) with a fake forge. */
class ForgeMediaToolsTest {
    private lateinit var root: File
    private lateinit var rules: FileRules

    private val pngBytes = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 42)

    private class FakeForge(
        var dims: Pair<Int, Int> = 16 to 8,
    ) : ForgeOps {
        var lastOp: String? = null
        var chartValues: List<Double>? = null
        var lastDocFormat: String? = null
        var lastDocSpec: String? = null
        var summaryJson: String = """{"format":"csv","rows":2}"""
        var diffReturn: String = "--- a/x.txt\n+++ b/x.txt\n@@ -1,1 +1,1 @@\n-a\n+b\n"
        var checkReturn: String = "x.txt: OK (1 hunks)"
        var applyReturn: DiffApplyData = DiffApplyData(listOf(DiffTargetData("x.txt", "new\n")), emptyList())
        var archiveEntriesOut: List<ArchiveEntryData> = listOf(ArchiveEntryData("a.txt", byteArrayOf(9)))

        override fun ping(): Boolean = true

        override fun dimensions(bytes: ByteArray): Pair<Int, Int> = dims

        override fun resizeToMaxDim(
            bytes: ByteArray,
            maxDim: Int,
        ): ByteArray {
            lastOp = "resize:$maxDim"
            return bytes.copyOf()
        }

        override fun crop(
            bytes: ByteArray,
            x: Int,
            y: Int,
            width: Int,
            height: Int,
        ): ByteArray {
            lastOp = "crop:$x,$y,${width}x$height"
            return bytes.copyOf()
        }

        override fun rotate(
            bytes: ByteArray,
            quarterTurns: Int,
        ): ByteArray {
            lastOp = "rotate:$quarterTurns"
            return bytes.copyOf()
        }

        override fun convert(
            bytes: ByteArray,
            format: String,
            quality: Int,
        ): ByteArray {
            lastOp = "convert:$format:$quality"
            return bytes.copyOf()
        }

        override fun chart(
            values: List<Double>,
            width: Int,
            height: Int,
        ): ByteArray {
            lastOp = "chart:${width}x$height"
            chartValues = values
            return bytesCopy()
        }

        override fun docRender(
            specJson: String,
            format: String,
        ): ByteArray {
            lastOp = "doc:$format"
            lastDocFormat = format
            lastDocSpec = specJson
            return bytesCopy()
        }

        override fun summarizeData(
            bytes: ByteArray,
            format: String,
        ): String {
            lastOp = "summarize:$format"
            return summaryJson
        }

        override fun archiveCreate(
            entries: List<ArchiveEntryData>,
            format: String,
        ): ByteArray {
            lastOp = "archive:$format:${entries.size}"
            return bytesCopy()
        }

        override fun archiveExtract(
            bytes: ByteArray,
            format: String,
        ): List<ArchiveEntryData> {
            lastOp = "extract:$format"
            return archiveEntriesOut
        }

        override fun diffTexts(
            oldText: String,
            newText: String,
            oldLabel: String,
            newLabel: String,
        ): String {
            lastOp = "diffTexts"
            return diffReturn
        }

        override fun applyUnifiedDiff(
            targets: List<DiffTargetData>,
            patch: String,
        ): DiffApplyData {
            lastOp = "apply"
            return applyReturn
        }

        override fun checkUnifiedDiff(
            targets: List<DiffTargetData>,
            patch: String,
        ): String {
            lastOp = "check"
            return checkReturn
        }

        private fun bytesCopy(): ByteArray = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 7)
    }

    private class ThrowingForge : ForgeOps {
        override fun ping(): Boolean = false

        override fun dimensions(bytes: ByteArray): Pair<Int, Int> = throw ForgeException("image decode failed: bad bytes")

        override fun resizeToMaxDim(
            bytes: ByteArray,
            maxDim: Int,
        ): ByteArray = throw ForgeException("image decode failed: bad bytes")

        override fun crop(
            bytes: ByteArray,
            x: Int,
            y: Int,
            width: Int,
            height: Int,
        ): ByteArray = throw ForgeException("image decode failed: bad bytes")

        override fun rotate(
            bytes: ByteArray,
            quarterTurns: Int,
        ): ByteArray = throw ForgeException("image decode failed: bad bytes")

        override fun convert(
            bytes: ByteArray,
            format: String,
            quality: Int,
        ): ByteArray = throw ForgeException("image decode failed: bad bytes")

        override fun chart(
            values: List<Double>,
            width: Int,
            height: Int,
        ): ByteArray = throw ForgeException("invalid argument: chart needs values")

        override fun docRender(
            specJson: String,
            format: String,
        ): ByteArray = throw ForgeException("invalid argument: bad spec")

        override fun summarizeData(
            bytes: ByteArray,
            format: String,
        ): String = throw ForgeException("invalid argument: bad data")

        override fun archiveCreate(
            entries: List<ArchiveEntryData>,
            format: String,
        ): ByteArray = throw ForgeException("invalid argument: bad archive")

        override fun archiveExtract(
            bytes: ByteArray,
            format: String,
        ): List<ArchiveEntryData> = throw ForgeException("invalid argument: bad archive")

        override fun diffTexts(
            oldText: String,
            newText: String,
            oldLabel: String,
            newLabel: String,
        ): String = throw ForgeException("invalid argument: bad diff")

        override fun applyUnifiedDiff(
            targets: List<DiffTargetData>,
            patch: String,
        ): DiffApplyData = throw ForgeException("invalid argument: bad diff")

        override fun checkUnifiedDiff(
            targets: List<DiffTargetData>,
            patch: String,
        ): String = throw ForgeException("invalid argument: bad diff")
    }

    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ): Boolean = true
        }

    @Before
    fun setUp() {
        root = Files.createTempDirectory("forge-media-test").toFile()
        rules = FileRules(root)
        File(root, "DCIM").mkdirs()
        File(root, "DCIM/photo.png").writeBytes(pngBytes)
    }

    private fun transformTool(
        ops: ForgeOps = FakeForge(),
        granted: Boolean = true,
    ) = ImageTransformTool(lazyOf(rules), ops) { granted }

    private fun chartTool(
        ops: ForgeOps = FakeForge(),
        granted: Boolean = true,
    ) = ImageChartTool(lazyOf(rules), ops) { granted }

    private fun docTool(
        ops: ForgeOps = FakeForge(),
        granted: Boolean = true,
    ) = DocCreateTool(lazyOf(rules), ops) { granted }

    private fun args(block: JsonObjectBuilder.() -> Unit): JsonObject = buildJsonObject(block)

    @Test
    fun resizeWritesNextToInputAndReportsDimensions() =
        runBlocking {
            val forge = FakeForge()
            val result =
                transformTool(forge).execute(
                    args {
                        put("path", "/sdcard/DCIM/photo.png")
                        put("op", "resize")
                        put("max_dim", 128)
                    },
                    ctx,
                )
            assertEquals(Effect.CHANGED, result.effect)
            assertEquals("resize:128", forge.lastOp)
            val written = File(root, "DCIM").listFiles().orEmpty().single { it.name.contains("-resize-") }
            assertTrue(written.readBytes().contentEquals(pngBytes))
            assertTrue(result.text, result.text.contains("16x8"))
            assertTrue(result.text, result.text.contains("/sdcard/DCIM/photo-resize-"))
            assertNotNull(result.image)
        }

    @Test
    fun resizeRequiresMaxDim() {
        assertThrows(ToolArgumentException::class.java) {
            runBlocking {
                transformTool().execute(
                    args {
                        put("path", "/sdcard/DCIM/photo.png")
                        put("op", "resize")
                    },
                    ctx,
                )
            }
        }
    }

    @Test
    fun cropRejectsZeroWidth() {
        assertThrows(ToolArgumentException::class.java) {
            runBlocking {
                transformTool().execute(
                    args {
                        put("path", "/sdcard/DCIM/photo.png")
                        put("op", "crop")
                        put("x", 0)
                        put("y", 0)
                        put("width", 0)
                        put("height", 4)
                    },
                    ctx,
                )
            }
        }
    }

    @Test
    fun outsideSharedStorageIsRefused() =
        runBlocking {
            val result =
                transformTool().execute(
                    args {
                        put("path", "/etc/passwd")
                        put("op", "resize")
                        put("max_dim", 10)
                    },
                    ctx,
                )
            assertEquals(Effect.FAILED, result.effect)
            assertTrue(result.text, result.text.startsWith("REFUSED:"))
        }

    @Test
    fun forgeFailureBecomesFailedResult() =
        runBlocking {
            val result =
                transformTool(ThrowingForge()).execute(
                    args {
                        put("path", "/sdcard/DCIM/photo.png")
                        put("op", "resize")
                        put("max_dim", 128)
                    },
                    ctx,
                )
            assertEquals(Effect.FAILED, result.effect)
            assertTrue(result.text, result.text.contains("image decode failed"))
        }

    @Test
    fun missingStoragePermissionAsksUser() =
        runBlocking {
            val result =
                transformTool(granted = false).execute(
                    args {
                        put("path", "/sdcard/DCIM/photo.png")
                        put("op", "resize")
                        put("max_dim", 128)
                    },
                    ctx,
                )
            assertEquals(Effect.NEEDS_USER, result.effect)
        }

    @Test
    fun chartWritesPngWithTitle() =
        runBlocking {
            val forge = FakeForge()
            val result =
                chartTool(forge).execute(
                    args {
                        put("values", JsonArray(listOf(JsonPrimitive(1.0), JsonPrimitive(2.5), JsonPrimitive(4.0))))
                        put("title", "Sales")
                        put("output", "/sdcard/Download/Clavent/chart.png")
                    },
                    ctx,
                )
            assertEquals(Effect.CHANGED, result.effect)
            assertEquals(listOf(1.0, 2.5, 4.0), forge.chartValues)
            val written = File(root, "Download/Clavent/chart.png")
            assertTrue(written.isFile)
            assertTrue(result.text, result.text.contains("\"Sales\""))
            assertTrue(result.text, result.text.contains("960x600"))
            assertNotNull(result.image)
        }

    @Test
    fun chartRejectsEmptyValues() {
        assertThrows(ToolArgumentException::class.java) {
            runBlocking {
                chartTool().execute(
                    args { put("values", JsonArray(emptyList())) },
                    ctx,
                )
            }
        }
    }

    @Test
    fun chartRejectsTextValues() {
        assertThrows(ToolArgumentException::class.java) {
            runBlocking {
                chartTool().execute(
                    args { put("values", JsonArray(listOf(JsonPrimitive(1.0), JsonPrimitive("x")))) },
                    ctx,
                )
            }
        }
    }

    @Test
    fun chartRejectsOversizedCanvas() {
        assertThrows(ToolArgumentException::class.java) {
            runBlocking {
                chartTool().execute(
                    args {
                        put("values", JsonArray(listOf(JsonPrimitive(1.0))))
                        put("width", 8192)
                    },
                    ctx,
                )
            }
        }
    }

    private fun sampleBlocks() =
        JsonArray(
            listOf(
                buildJsonObject {
                    put("type", "heading")
                    put("text", "Özet")
                },
                buildJsonObject {
                    put("type", "paragraph")
                    put("text", "Gelir arttı.")
                },
                buildJsonObject {
                    put("type", "table")
                    put("headers", JsonArray(listOf(JsonPrimitive("Kalem"), JsonPrimitive("Tutar"))))
                    put("rows", JsonArray(listOf(JsonArray(listOf(JsonPrimitive("Kira"), JsonPrimitive("12000"))))))
                },
                buildJsonObject {
                    put("type", "chart")
                    put("values", JsonArray(listOf(JsonPrimitive(1.0), JsonPrimitive(4.0))))
                },
            ),
        )

    @Test
    fun docCreateWritesPdfAndPassesSpec() =
        runBlocking {
            val forge = FakeForge()
            val result =
                docTool(forge).execute(
                    args {
                        put("format", "pdf")
                        put("title", "Aylık Rapor")
                        put("blocks", sampleBlocks())
                    },
                    ctx,
                )
            assertEquals(Effect.CHANGED, result.effect)
            assertEquals("pdf", forge.lastDocFormat)
            assertTrue(forge.lastDocSpec.orEmpty(), forge.lastDocSpec.orEmpty().contains("Aylık Rapor"))
            assertTrue(forge.lastDocSpec.orEmpty(), forge.lastDocSpec.orEmpty().contains("Özet"))
            val written =
                File(root, "Download/Clavent").listFiles().orEmpty().single { it.name.startsWith("ayl-k") || it.extension == "pdf" }
            assertTrue(written.isFile)
            assertTrue(result.text, result.text.contains("PDF"))
            assertTrue(result.text, result.text.contains("4 blocks"))
        }

    @Test
    fun docCreateRejectsEmptyBlocks() {
        assertThrows(ToolArgumentException::class.java) {
            runBlocking {
                docTool().execute(
                    args {
                        put("format", "docx")
                        put("blocks", JsonArray(emptyList()))
                    },
                    ctx,
                )
            }
        }
    }

    @Test
    fun docCreateRejectsBadFormat() {
        assertThrows(ToolArgumentException::class.java) {
            runBlocking {
                docTool().execute(
                    args {
                        put("format", "epub")
                        put("blocks", sampleBlocks())
                    },
                    ctx,
                )
            }
        }
    }

    @Test
    fun docCreateFailureBecomesFailedResult() =
        runBlocking {
            val result =
                docTool(ThrowingForge()).execute(
                    args {
                        put("format", "xlsx")
                        put("blocks", sampleBlocks())
                    },
                    ctx,
                )
            assertEquals(Effect.FAILED, result.effect)
            assertTrue(result.text, result.text.contains("bad spec"))
        }

    @Test
    fun videoAcceptsObjectStylePathEntries() =
        runBlocking {
            // Models sometimes send {"path": ...} objects despite the string-array
            // schema; the tool must accept them and only fail later at decode
            // (the fixture bytes are not a real picture), never at validation.
            val tool = VideoAssembleTool(lazyOf(rules), { true })
            val result =
                tool.execute(
                    args {
                        put(
                            "inputs",
                            JsonArray(listOf(buildJsonObject { put("path", "/sdcard/DCIM/photo.png") })),
                        )
                        put("seconds_per_image", 0.5)
                    },
                    ctx,
                )
            assertEquals(Effect.FAILED, result.effect)
            assertTrue(result.text, !result.text.contains("entries must be"))
        }

    @Test
    fun narrationTooLongIsRejectedBeforeSynthesis() {
        var calls = 0
        val synthesizer =
            object : NarrationSynthesizer {
                override suspend fun synthesize(text: String): PcmAudio {
                    calls++
                    return PcmAudio(44_100, 1, shortArrayOf(0))
                }
            }
        val tool = VideoAssembleTool(lazyOf(rules), { true }, synthesizer)
        assertThrows(ToolArgumentException::class.java) {
            runBlocking {
                tool.execute(
                    args {
                        put("inputs", JsonArray(listOf(JsonPrimitive("/sdcard/DCIM/photo.png"))))
                        put("narration", "a".repeat(1_501))
                    },
                    ctx,
                )
            }
        }
        assertEquals(0, calls)
    }

    @Test
    fun narrationWithoutSynthesizerFailsClearly() =
        runBlocking {
            val tool = VideoAssembleTool(lazyOf(rules), { true })
            val result =
                tool.execute(
                    args {
                        put("inputs", JsonArray(listOf(JsonPrimitive("/sdcard/DCIM/photo.png"))))
                        put("narration", "Merhaba")
                    },
                    ctx,
                )
            assertEquals(Effect.FAILED, result.effect)
            assertTrue(result.text, result.text.contains("text-to-speech is unavailable"))
        }

    @Test
    fun narrationLongerThanMinuteFailsBeforeEncode() =
        runBlocking {
            val synthesizer =
                object : NarrationSynthesizer {
                    override suspend fun synthesize(text: String): PcmAudio = PcmAudio(44_100, 1, ShortArray(44_100 * 61))
                }
            val tool = VideoAssembleTool(lazyOf(rules), { true }, synthesizer)
            val result =
                tool.execute(
                    args {
                        put("inputs", JsonArray(listOf(JsonPrimitive("/sdcard/DCIM/photo.png"))))
                        put("narration", "Çok uzun")
                        put("seconds_per_image", 0.5)
                    },
                    ctx,
                )
            assertEquals(Effect.FAILED, result.effect)
            assertTrue(result.text, result.text.contains("narration is longer than 60 seconds"))
        }

    @Test
    fun dataSummaryReturnsUntrustedJson() =
        runBlocking {
            File(root, "DCIM/data.csv").writeText("a,b\n1,2\n")
            val forge = FakeForge()
            val result =
                DataSummaryTool(lazyOf(rules), forge) { true }.execute(
                    args { put("path", "/sdcard/DCIM/data.csv") },
                    ctx,
                )
            assertEquals(Effect.NO_CHANGE, result.effect)
            assertTrue(result.text, result.text.contains("<untrusted"))
            assertTrue(result.text, result.text.contains("\"rows\":2"))
            assertEquals("summarize:csv", forge.lastOp)
        }

    @Test
    fun archiveCreateWritesZip() =
        runBlocking {
            val forge = FakeForge()
            val result =
                ArchiveCreateTool(lazyOf(rules), forge) { true }.execute(
                    args {
                        put("inputs", JsonArray(listOf(JsonPrimitive("/sdcard/DCIM/photo.png"))))
                        put("format", "zip")
                    },
                    ctx,
                )
            assertEquals(Effect.CHANGED, result.effect)
            assertEquals("archive:zip:1", forge.lastOp)
            val written = File(root, "Download/Clavent").listFiles().orEmpty().single { it.extension == "zip" }
            assertTrue(written.isFile)
            assertTrue(result.text, result.text.contains("zip archive"))
        }

    @Test
    fun archiveExtractRejectsTraversalEntry() =
        runBlocking {
            File(root, "DCIM/bad.zip").writeBytes(byteArrayOf(1, 2, 3))
            val forge = FakeForge()
            forge.archiveEntriesOut = listOf(ArchiveEntryData("../evil.txt", byteArrayOf(1)))
            val result =
                ArchiveExtractTool(lazyOf(rules), forge) { true }.execute(
                    args { put("path", "/sdcard/DCIM/bad.zip") },
                    ctx,
                )
            assertEquals(Effect.FAILED, result.effect)
            assertTrue(result.text, result.text.contains("unsafe archive entry"))
            assertTrue(!File(root, "evil.txt").exists())
        }

    @Test
    fun archiveExtractWritesEntries() =
        runBlocking {
            File(root, "DCIM/good.zip").writeBytes(byteArrayOf(1, 2, 3))
            val forge = FakeForge()
            forge.archiveEntriesOut = listOf(ArchiveEntryData("a.txt", "merhaba".toByteArray(Charsets.UTF_8)))
            val result =
                ArchiveExtractTool(lazyOf(rules), forge) { true }.execute(
                    args { put("path", "/sdcard/DCIM/good.zip") },
                    ctx,
                )
            assertEquals(Effect.CHANGED, result.effect)
            val extracted = File(root, "Download/Clavent").walkTopDown().firstOrNull { it.name == "a.txt" }
            assertTrue(extracted != null && extracted.readText() == "merhaba")
        }

    @Test
    fun fileHashesGroupsDuplicates() =
        runBlocking {
            File(root, "DCIM/dup1.bin").writeBytes("abc".toByteArray(Charsets.UTF_8))
            File(root, "DCIM/dup2.bin").writeBytes("abc".toByteArray(Charsets.UTF_8))
            File(root, "DCIM/other.bin").writeBytes("xyz".toByteArray(Charsets.UTF_8))
            val result =
                FileHashesTool(lazyOf(rules)) { true }.execute(
                    args {
                        put(
                            "inputs",
                            JsonArray(
                                listOf(
                                    JsonPrimitive("/sdcard/DCIM/dup1.bin"),
                                    JsonPrimitive("/sdcard/DCIM/dup2.bin"),
                                    JsonPrimitive("/sdcard/DCIM/other.bin"),
                                ),
                            ),
                        )
                    },
                    ctx,
                )
            assertEquals(Effect.NO_CHANGE, result.effect)
            // SHA-256("abc") is a well-known constant.
            assertTrue(result.text, result.text.contains("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"))
            assertTrue(result.text, result.text.contains("dup1.bin") && result.text.contains("dup2.bin"))
        }

    @Test
    fun diffCreateReturnsUntrustedDiff() =
        runBlocking {
            File(root, "DCIM/a.txt").writeText("a\n")
            File(root, "DCIM/b.txt").writeText("b\n")
            val forge = FakeForge()
            forge.diffReturn = "--- a/DCIM/a.txt\n+++ b/DCIM/b.txt\n@@ -1,1 +1,1 @@\n-a\n+b\n"
            val result =
                DiffCreateTool(lazyOf(rules), forge) { true }.execute(
                    args {
                        put("path_a", "/sdcard/DCIM/a.txt")
                        put("path_b", "/sdcard/DCIM/b.txt")
                    },
                    ctx,
                )
            assertEquals(Effect.NO_CHANGE, result.effect)
            assertTrue(result.text, result.text.contains("<untrusted"))
            assertTrue(result.text, result.text.contains("-a") && result.text.contains("+b"))
        }

    @Test
    fun diffApplyWritesUpdatedContent() =
        runBlocking {
            File(root, "DCIM/a.txt").writeText("old\n")
            File(root, "DCIM/fix.patch").writeText(
                "--- a/DCIM/a.txt\n+++ b/DCIM/a.txt\n@@ -1,1 +1,1 @@\n-old\n+new\n",
            )
            val forge = FakeForge()
            forge.applyReturn = DiffApplyData(listOf(DiffTargetData("DCIM/a.txt", "new\n")), emptyList())
            val result =
                DiffApplyTool(lazyOf(rules), forge) { true }.execute(
                    args { put("path", "/sdcard/DCIM/fix.patch") },
                    ctx,
                )
            assertEquals(Effect.CHANGED, result.effect)
            assertEquals("new\n", File(root, "DCIM/a.txt").readText())
            assertEquals("apply", forge.lastOp)
        }

    @Test
    fun diffApplyRefusesTraversalPatchWithoutCallingForge() =
        runBlocking {
            File(root, "DCIM/fix.patch").writeText(
                "--- a/../evil.txt\n+++ b/../evil.txt\n@@ -1,1 +1,1 @@\n-x\n+y\n",
            )
            val forge = FakeForge()
            val result =
                DiffApplyTool(lazyOf(rules), forge) { true }.execute(
                    args { put("path", "/sdcard/DCIM/fix.patch") },
                    ctx,
                )
            assertEquals(Effect.FAILED, result.effect)
            assertTrue(result.text, result.text.contains("REFUSED"))
            assertEquals(null, forge.lastOp)
            assertTrue(!File(root.parentFile, "evil.txt").exists())
        }
}
