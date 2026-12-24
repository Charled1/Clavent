package dev.clavent.voice

import com.google.protobuf.CodedOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PiperImportsTest {
    @get:Rule val root = TemporaryFolder()

    private fun archive(
        extra: String? = null,
        comment: String = "piper",
        complete: Boolean = true,
    ) = ByteArrayOutputStream().also { target ->
        ZipOutputStream(target).use { zip ->
            fun entry(
                path: String,
                data: ByteArray,
            ) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(data)
                zip.closeEntry()
            }
            val model = ByteArrayOutputStream()
            val proto = CodedOutputStream.newInstance(model)
            proto.writeByteArray(7, ByteArray(1024 * 1024))
            for ((k, v) in mapOf("model_type" to "vits", "voice" to "tr", "sample_rate" to "22050", "comment" to comment)) {
                val meta = ByteArrayOutputStream()
                val fields = CodedOutputStream.newInstance(meta)
                fields.writeString(1, k)
                fields.writeString(2, v)
                fields.flush()
                proto.writeByteArray(14, meta.toByteArray())
            }
            proto.flush()
            entry("voice/Demo.onnx", model.toByteArray())
            if (complete) entry("voice/tokens.txt", (0..12).joinToString("\n") { "a $it" }.toByteArray())
            for (name in listOf("phondata", "phonindex", "phontab", "intonations")) {
                entry("voice/espeak-ng-data/$name", byteArrayOf(1))
            }
            if (extra != null) entry(extra, byteArrayOf(1))
        }
    }.toByteArray().inputStream()

    @Test fun importsStaySeparateAndOnlySelectionPersists() {
        val bank = PiperImports(root.root)
        val first = bank.install(archive())
        assertNull(bank.selected())
        bank.select(first)
        val other = bank.install(archive())
        assertEquals("Demo", first.name)
        assertEquals(first, PiperImports(root.root).selected())
        bank.remove(other)
        assertEquals(listOf(first), bank.list())
        bank.remove(first)
        assertNull(bank.selected())
        assertTrue(bank.list().isEmpty())
    }

    @Test fun unsafeIncompleteOrIncompatiblePackagesLeaveNoFiles() {
        val bank = PiperImports(root.root)
        for (input in listOf(
            archive("../bad"),
            archive("voice/second.onnx"),
            archive(comment = "other"),
            archive(complete = false),
            archive("other/espeak-ng-data/foo"),
            byteArrayOf(0).inputStream(),
        )) {
            assertTrue(runCatching { bank.install(input) }.isFailure)
            assertTrue(root.root.listFiles()!!.isEmpty())
        }
    }
}
