package dev.clavent.chat

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

/**
 * The zip half of a Stitch 44 import: a package may contribute exactly one SKILL.md (at its root or one
 * folder deep). Entries are never written to disk — the bytes are capped while streaming, a path that
 * climbs out of the package or a second SKILL.md refuses the whole package, and any other file refuses
 * it too rather than being quietly dropped. [SkillImport.parseMarkdown] then checks the one file.
 */
internal object SkillImportZip {
    private const val MAX_ENTRIES = 64
    private const val BUFFER_SIZE = 8192

    private class Scan {
        var skillBytes: ByteArray? = null
        var reason: SkillImport.Reason? = null
        var sawOtherFile = false
        var count = 0
    }

    fun parse(bytes: ByteArray): SkillImport.Result {
        val scan = Scan()
        val failure =
            runCatching {
                ZipInputStream(ByteArrayInputStream(bytes), StandardCharsets.UTF_8).use { zip ->
                    var entry: ZipEntry? = zip.nextEntry
                    while (entry != null && scan.reason == null) {
                        scanEntry(zip, entry, scan)
                        entry = zip.nextEntry
                    }
                }
            }.exceptionOrNull()
        val reason = scan.reason
        val found = scan.skillBytes
        return when {
            failure != null -> SkillImport.Result.Rejected(SkillImport.Reason.INVALID_PACKAGE)
            reason != null -> SkillImport.Result.Rejected(reason)
            found == null -> SkillImport.Result.Rejected(SkillImport.Reason.PACKAGE_NO_SKILL)
            scan.sawOtherFile -> SkillImport.Result.Rejected(SkillImport.Reason.PACKAGE_UNSUPPORTED_CONTENT)
            else -> SkillImport.parseMarkdown(found, fromPackage = true)
        }
    }

    private fun scanEntry(
        zip: ZipInputStream,
        entry: ZipEntry,
        scan: Scan,
    ) {
        scan.count++
        val entryName = entry.name
        scan.reason =
            when {
                scan.count > MAX_ENTRIES -> SkillImport.Reason.TOO_LARGE
                isTraversal(entryName) -> SkillImport.Reason.PACKAGE_TRAVERSAL
                entry.isDirectory -> null
                !isSkillPath(entryName) -> {
                    scan.sawOtherFile = true
                    null
                }
                scan.skillBytes != null -> SkillImport.Reason.PACKAGE_MULTIPLE_SKILL
                else -> {
                    val read = readCapped(zip)
                    scan.skillBytes = read
                    if (read.size > SkillImport.MAX_SKILL_BYTES) SkillImport.Reason.TOO_LARGE else null
                }
            }
    }

    private fun isTraversal(name: String): Boolean {
        val absolute = name.startsWith("/") || name.startsWith("\\")
        val separator = name.contains('\\') || name.contains(':')
        val climbing = name.trimEnd('/').split('/').any { it.isEmpty() || it == ".." || it == "." }
        return name.isEmpty() || absolute || separator || climbing
    }

    private fun isSkillPath(name: String): Boolean {
        val parts = name.split('/')
        return parts.size <= 2 && parts.last() == "SKILL.md"
    }

    private fun readCapped(zip: ZipInputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER_SIZE)
        while (out.size() <= SkillImport.MAX_SKILL_BYTES) {
            val read = zip.read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }
}
