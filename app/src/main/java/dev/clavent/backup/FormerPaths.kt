package dev.clavent.backup

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Old chats, projects and settings hold absolute paths of the install they come from. A backup made under the app's
 * former package name opens in this one, so those paths are pointed at this install's own folder before they land.
 * Works on the staged text files only, line by line; databases and other binary files are left as they are. The engine's
 * own session logs are compressed and move at engine start (`former-home.mjs`); its attachments are named by their digest.
 */
internal object FormerPaths {
    /** The first name, and today's Clavent, whose records come over when the user asks for them. */
    private const val FORMER_PACKAGES = """dev\.(?:claudephone|clavent)"""
    private const val PROBE_BYTES = 4096
    private val ENGINE_OWN = listOf("sessions", "attachments").map { "${BackupArchive.DIR_FILES}/dsh-home/$it/" }

    /** `/` may stand escaped in JSON. A longer package name (`….forge`) is another app. */
    private val FORMER = Regex("""(\\?/data\\?/(?:user\\?/0|data)\\?/)$FORMER_PACKAGES(?![\w.])""")

    fun rewrite(
        extracted: File,
        manifest: BackupManifest,
        filesDir: File,
    ) {
        val own = filesDir.absoluteFile.parentFile?.name ?: return
        (manifest.files.map { it.entry } + manifest.sharedPrefs.map { it.entry })
            .filterNot { entry -> ENGINE_OWN.any(entry::startsWith) }
            .map { BackupArchive.safeResolve(extracted, it) }
            .filter(::isText)
            .forEach { rewriteFile(it, own) }
    }

    fun rewriteLine(
        line: String,
        own: String,
    ): String = FORMER.replace(line) { it.groupValues[1] + own }

    private fun isText(file: File): Boolean =
        file.inputStream().use { input ->
            val head = ByteArray(PROBE_BYTES)
            val read = input.read(head)
            read > 0 && (0 until read).none { head[it] == 0.toByte() }
        }

    /** Byte for byte (Latin-1) apart from the paths, whatever the file's own encoding is. */
    private fun rewriteFile(
        file: File,
        own: String,
    ) {
        val staged = File(file.parentFile, file.name + ".moved")
        file.inputStream().buffered().use { input ->
            staged.outputStream().buffered().use { out ->
                while (true) {
                    val line = nextLine(input) ?: break
                    out.write(rewriteLine(line, own).toByteArray(Charsets.ISO_8859_1))
                }
            }
        }
        Files.move(staged.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    /** The next line with its own line end, or null at the end of the file. */
    private fun nextLine(input: InputStream): String? {
        val line = ByteArrayOutputStream()
        while (true) {
            val byte = input.read()
            if (byte < 0) break
            line.write(byte)
            if (byte == '\n'.code) break
        }
        return if (line.size() == 0) null else String(line.toByteArray(), Charsets.ISO_8859_1)
    }
}
