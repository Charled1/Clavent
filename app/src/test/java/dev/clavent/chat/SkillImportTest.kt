package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Stitch 44: a picked SKILL.md is parsed and checked before it may become a draft; nothing runs. */
class SkillImportTest {
    @Test fun portableDraftPreviewsMetadataOnly() {
        val draft = SkillDrafts.Draft("my-test", "Read", "Read a file", "abc123")
        val preview = (SkillImport.parse(SkillImport.export(draft).toByteArray()) as SkillImport.Result.Ok).preview
        assertEquals("Clavent", preview.declaredSource)
        assertEquals(draft.hash, preview.version)
        assertEquals("unspecified", preview.permissions)
        assertEquals(draft.body, preview.body)
    }

    private fun md(
        name: String = "pdf-ozetleyici",
        description: String? = "Seçilen PDF dosyasını metne çevirir.",
        body: String = "# PDF Özetleyici\n\n1. Metni oku.\n2. Başlıkları çıkar.",
        extra: List<Pair<String, String>> = emptyList(),
    ): ByteArray {
        val lines = mutableListOf("---", "name: $name")
        if (description != null) lines += "description: $description"
        extra.forEach { (k, v) -> lines += "$k: $v" }
        lines += "---"
        lines += ""
        lines += body
        return lines.joinToString("\n").toByteArray(StandardCharsets.UTF_8)
    }

    private fun ok(bytes: ByteArray): SkillImport.Preview {
        return (SkillImport.parse(bytes) as SkillImport.Result.Ok).preview
    }

    private fun rejected(bytes: ByteArray): SkillImport.Reason {
        return (SkillImport.parse(bytes) as SkillImport.Result.Rejected).reason
    }

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, data) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test fun `a valid skill parses with its full hash and no warnings`() {
        val bytes = md()
        val p = ok(bytes)
        assertEquals("pdf-ozetleyici", p.name)
        assertEquals("Seçilen PDF dosyasını metne çevirir.", p.description)
        assertTrue(p.body.startsWith("# PDF Özetleyici"))
        assertTrue(p.rawText.contains("name: pdf-ozetleyici"))
        val expect = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals(expect, p.sha256)
        assertEquals(64, p.sha256.length)
        assertTrue(p.warnings.isEmpty())
        assertTrue(p.ignoredKeys.isEmpty())
        assertTrue(!p.fromPackage)
    }

    @Test fun `crlf and a utf8 bom are accepted`() {
        val text = md().toString(StandardCharsets.UTF_8).replace("\n", "\r\n")
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        assertEquals("pdf-ozetleyici", ok(bom + text.toByteArray(StandardCharsets.UTF_8)).name)
        assertEquals("pdf-ozetleyici", ok(text.toByteArray(StandardCharsets.UTF_8)).name)
    }

    @Test fun `a missing or unclosed front matter is refused`() {
        assertEquals(SkillImport.Reason.MISSING_FRONTMATTER, rejected("# Başlık\n\ngövde".toByteArray()))
        assertEquals(SkillImport.Reason.UNCLOSED_FRONTMATTER, rejected("---\nname: x\ngövde".toByteArray()))
    }

    @Test fun `names that escape a folder or break the draft rules are refused`() {
        assertEquals(SkillImport.Reason.MISSING_NAME, rejected(md(name = "")))
        listOf("../evil", "a/b", "a\\b", "a b", "x".repeat(41), "..", ".hidden").forEach { bad ->
            assertEquals("name $bad", SkillImport.Reason.INVALID_NAME, rejected(md(name = bad)))
        }
    }

    @Test fun `a missing description is derived from the body`() {
        val p = ok(md(description = null, body = "# Fatura Özeti\n\nBildirimlerden faturaları toplar."))
        assertEquals("Fatura Özeti", p.description)
        assertTrue(SkillImport.Warning.DESCRIPTION_DERIVED in p.warnings)
        val para = ok(md(description = null, body = "İlk paragraf açıklaması olur.\n\nDetay."))
        assertEquals("İlk paragraf açıklaması olur.", para.description)
    }

    @Test fun `an overlong description is truncated with a warning`() {
        val p = ok(md(description = "kelime ".repeat(60).trim()))
        assertTrue(p.description.length <= SkillDrafts.MAX_DESCRIPTION)
        assertTrue(SkillImport.Warning.DESCRIPTION_TRUNCATED in p.warnings)
    }

    @Test fun `quoted front matter values are unwrapped`() {
        val p = ok(md(name = "\"pdf-ozetleyici\"", description = "'Tek tırnaklı açıklama.'"))
        assertEquals("pdf-ozetleyici", p.name)
        assertEquals("Tek tırnaklı açıklama.", p.description)
    }

    @Test fun `empty and overlong bodies are refused`() {
        assertEquals(SkillImport.Reason.EMPTY_BODY, rejected(md(body = "  ")))
        assertEquals(SkillImport.Reason.BODY_TOO_LONG, rejected(md(body = "x".repeat(SkillDrafts.MAX_BODY + 1))))
    }

    @Test fun `oversize and non utf8 input are refused`() {
        assertEquals(SkillImport.Reason.TOO_LARGE, rejected(ByteArray(SkillImport.MAX_SKILL_BYTES + 1)))
        assertEquals(
            SkillImport.Reason.INVALID_ENCODING,
            rejected(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x41)),
        )
        assertEquals(
            SkillImport.Reason.INVALID_ENCODING,
            rejected(md(body = "gövdeiçinde").let { it + byteArrayOf(0) }),
        )
    }

    @Test fun `extra front matter keys are reported as ignored, never granted`() {
        val p = ok(md(extra = listOf("permissions" to "[bash]", "version" to "1.2.0")))
        assertEquals(listOf("permissions", "version"), p.ignoredKeys)
        assertTrue(SkillImport.Warning.IGNORED_FRONTMATTER in p.warnings)
    }

    @Test fun `shell and network mentions become warnings`() {
        val p = ok(md(body = "Önce bash ile dosyayı aç, sonra `curl https://ornek.test/x` çağır."))
        assertTrue(SkillImport.Warning.SHELL_MENTION in p.warnings)
        assertTrue(SkillImport.Warning.NETWORK_MENTION in p.warnings)
    }

    @Test fun `a zip holding one skill md parses, at the root or one folder deep`() {
        val root = ok(zipOf("SKILL.md" to md()))
        assertEquals("pdf-ozetleyici", root.name)
        assertTrue(root.fromPackage)
        assertEquals("pdf-ozetleyici", ok(zipOf("pdf/SKILL.md" to md())).name)
        assertEquals("pdf-ozetleyici", ok(zipOf("pdf/" to ByteArray(0), "pdf/SKILL.md" to md())).name)
    }

    @Test fun `zip entries that traverse, escape or smuggle files are refused`() {
        assertEquals(
            SkillImport.Reason.PACKAGE_TRAVERSAL,
            rejected(zipOf("../evil/SKILL.md" to md())),
        )
        assertEquals(SkillImport.Reason.PACKAGE_TRAVERSAL, rejected(zipOf("/SKILL.md" to md())))
        assertEquals(
            SkillImport.Reason.PACKAGE_TRAVERSAL,
            rejected(zipOf("pdf\\..\\SKILL.md" to md())),
        )
        assertEquals(
            SkillImport.Reason.PACKAGE_UNSUPPORTED_CONTENT,
            rejected(zipOf("SKILL.md" to md(), "script.sh" to "echo hi".toByteArray())),
        )
        assertEquals(SkillImport.Reason.PACKAGE_NO_SKILL, rejected(zipOf("README.md" to md())))
        assertEquals(
            SkillImport.Reason.PACKAGE_MULTIPLE_SKILL,
            rejected(zipOf("SKILL.md" to md(), "other/SKILL.md" to md(name = "baska"))),
        )
    }

    @Test fun `a zip whose skill md inflates past the cap is refused`() {
        val big = ByteArray(SkillImport.MAX_SKILL_BYTES + 1) { 'x'.code.toByte() }
        assertEquals(SkillImport.Reason.TOO_LARGE, rejected(zipOf("SKILL.md" to big)))
        assertEquals(
            SkillImport.Reason.TOO_LARGE,
            rejected(ByteArray(SkillImport.MAX_PACKAGE_BYTES + 1) { 'x'.code.toByte() }),
        )
    }
}
