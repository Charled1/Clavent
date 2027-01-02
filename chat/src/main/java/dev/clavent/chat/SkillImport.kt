package dev.clavent.chat

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Stitch 44: a SKILL.md the user picked (Storage Access Framework) or a zip holding exactly one, checked
 * before it may become a draft. The bytes are treated as untrusted text: nothing is executed, nothing is
 * written outside the draft folder, and extra front-matter fields (a `permissions:` list, say) grant
 * nothing — [SkillDrafts] regenerates the front matter from name and description only. A zip that carries
 * scripts or other files is refused instead of silently dropping them; a path that climbs out of the
 * package, an oversize or non-UTF-8 payload, and a name the draft store would reject never reach it.
 */
object SkillImport {
    enum class Warning {
        SHELL_MENTION,
        NETWORK_MENTION,
        IGNORED_FRONTMATTER,
        DESCRIPTION_DERIVED,
        DESCRIPTION_TRUNCATED,
    }

    enum class Reason {
        TOO_LARGE,
        INVALID_ENCODING,
        MISSING_FRONTMATTER,
        UNCLOSED_FRONTMATTER,
        MISSING_NAME,
        INVALID_NAME,
        EMPTY_BODY,
        BODY_TOO_LONG,
        INVALID_PACKAGE,
        PACKAGE_TRAVERSAL,
        PACKAGE_UNSUPPORTED_CONTENT,
        PACKAGE_NO_SKILL,
        PACKAGE_MULTIPLE_SKILL,
    }

    data class Preview(
        val name: String,
        val description: String,
        val body: String,
        val rawText: String,
        val sha256: String,
        val warnings: List<Warning>,
        val ignoredKeys: List<String>,
        val fromPackage: Boolean,
        val declaredSource: String? = null,
        val version: String? = null,
        val permissions: String? = null,
    )

    fun export(draft: SkillDrafts.Draft): String {
        fun field(
            i: Int,
            fallback: String,
        ) = draft.declarations.getOrNull(i)?.lineSequence()?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() } ?: fallback
        return "---\nname: ${draft.name}\ndescription: ${draft.description}\nsource: ${field(
            0,
            "Clavent",
        )}\nversion: ${field(1, draft.hash)}\npermissions: ${field(2, "unspecified")}\n---\n\n${draft.body}\n"
    }

    sealed interface Result {
        data class Ok(val preview: Preview) : Result

        data class Rejected(val reason: Reason) : Result
    }

    const val MAX_SKILL_BYTES = 64 * 1024
    const val MAX_PACKAGE_BYTES = 1024 * 1024

    private const val ZIP_HEADER_SIZE = 4
    private val NAME = Regex("[A-Za-z0-9_-]{1,40}")
    private val KEY = Regex("[A-Za-z0-9_-]+")
    private val SHELL_WORDS =
        Regex("(?i)\\b(bash|zsh|fish|powershell|shell|terminal|sudo|chmod)\\b|rm\\s+-rf|\\bsh\\s+-c\\b")
    private val NETWORK_WORDS = Regex("(?i)\\b(curl|wget)\\b|https?://")

    fun parse(bytes: ByteArray): Result =
        when {
            bytes.size > MAX_PACKAGE_BYTES -> Result.Rejected(Reason.TOO_LARGE)
            isZip(bytes) -> SkillImportZip.parse(bytes)
            else -> parseMarkdown(bytes, fromPackage = false)
        }

    private fun isZip(bytes: ByteArray): Boolean {
        if (bytes.size < ZIP_HEADER_SIZE) return false
        val prefix = bytes.copyOfRange(0, ZIP_HEADER_SIZE).toString(StandardCharsets.ISO_8859_1)
        return prefix == "PK\u0003\u0004" || prefix == "PK\u0005\u0006"
    }

    internal fun parseMarkdown(
        bytes: ByteArray,
        fromPackage: Boolean,
    ): Result {
        val normalized =
            decode(bytes)
                ?.removePrefix("\uFEFF")
                ?.replace("\r\n", "\n")
                ?.replace('\r', '\n')
        return when {
            bytes.size > MAX_SKILL_BYTES -> Result.Rejected(Reason.TOO_LARGE)
            normalized == null -> Result.Rejected(Reason.INVALID_ENCODING)
            normalized.contains('\u0000') -> Result.Rejected(Reason.INVALID_ENCODING)
            else -> parseText(normalized, sha256(bytes), fromPackage)
        }
    }

    private fun parseText(
        text: String,
        hash: String,
        fromPackage: Boolean,
    ): Result {
        val lines = text.lines()
        val end = lines.drop(1).indexOfFirst { it.trim() == "---" }
        val fields = if (end >= 0) frontmatter(lines.subList(1, end + 1)) else emptyMap()
        val name = fields["name"].orEmpty()
        val body = if (end >= 0) lines.drop(end + 2).joinToString("\n").trim() else ""
        val rejection = rejectionOf(lines.firstOrNull()?.trim(), end, name, body)
        if (rejection != null) return Result.Rejected(rejection)
        val warnings = mutableListOf<Warning>()
        val ignored = fields.keys.filter { it != "name" && it != "description" }.sorted()
        if (ignored.isNotEmpty()) warnings += Warning.IGNORED_FRONTMATTER
        var description = fields["description"].orEmpty().replace(Regex("\\s+"), " ").trim()
        if (description.isEmpty()) {
            description = deriveDescription(body) ?: name
            warnings += Warning.DESCRIPTION_DERIVED
        }
        if (description.length > SkillDrafts.MAX_DESCRIPTION) {
            description = truncate(description, SkillDrafts.MAX_DESCRIPTION)
            warnings += Warning.DESCRIPTION_TRUNCATED
        }
        if (SHELL_WORDS.containsMatchIn(body)) warnings += Warning.SHELL_MENTION
        if (NETWORK_WORDS.containsMatchIn(body)) warnings += Warning.NETWORK_MENTION
        return Result.Ok(
            Preview(
                name, description, body, text, hash, warnings, ignored, fromPackage,
                fields["source"]?.take(120), fields["version"]?.take(80), fields["permissions"]?.take(512),
            ),
        )
    }

    private fun rejectionOf(
        firstLine: String?,
        end: Int,
        name: String,
        body: String,
    ): Reason? =
        when {
            firstLine != "---" -> Reason.MISSING_FRONTMATTER
            end < 0 -> Reason.UNCLOSED_FRONTMATTER
            name.isBlank() -> Reason.MISSING_NAME
            !NAME.matches(name) -> Reason.INVALID_NAME
            body.isEmpty() -> Reason.EMPTY_BODY
            body.length > SkillDrafts.MAX_BODY -> Reason.BODY_TOO_LONG
            else -> null
        }

    private fun frontmatter(lines: List<String>): Map<String, String> {
        val out = linkedMapOf<String, String>()
        lines.forEach { line ->
            val sep = line.indexOf(':')
            val key = if (sep > 0) line.substring(0, sep).trim() else ""
            if (sep > 0 && KEY.matches(key) && key !in out) {
                out[key] = line.substring(sep + 1).trim().removeSurrounding("\"").removeSurrounding("'").trim()
            }
        }
        return out
    }

    private fun deriveDescription(body: String): String? =
        body.lines()
            .firstOrNull { it.isNotBlank() }
            ?.trimStart('#', ' ', '\t')
            ?.trim()
            ?.ifBlank { null }

    private fun truncate(
        text: String,
        max: Int,
    ): String {
        val cut = text.take(max)
        val space = cut.lastIndexOf(' ')
        return if (space > max / 2) cut.substring(0, space).trimEnd() else cut
    }

    private fun decode(bytes: ByteArray): String? =
        runCatching {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        }.getOrNull()

    private fun sha256(bytes: ByteArray): String {
        return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
