package dev.clavent.chat

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

private data class Tally(
    val copied: Int,
    val skipped: List<String>,
    val invalid: Int,
    val failed: Int,
)

/** Counts from one [LegacySkillsMigrator.runOnce]; names are recorded here, never logged with contents. */
data class LegacyMigrationResult(
    val copiedSkills: Int = 0,
    val copiedCommands: Int = 0,
    val skippedNames: List<String> = emptyList(),
    val invalid: Int = 0,
    val failed: Int = 0,
)

/**
 * One-time copy of the Claude Code era skills and commands left in the old rootfs
 * (`rootfs/root/.claude/skills/<name>/SKILL.md`, `rootfs/root/.claude/commands/<name>.md`, ADR-0029) into
 * the DSH user's skill root that [SkillShelf] and the engine scan. ADR-0066 (A4) removed the legacy
 * runtime but left the on-device rootfs in place, so this runs from app start, before the engine or
 * the shelf scans skills and before any future rootfs cleanup could delete the source.
 *
 * Skills copy as folders verbatim (auxiliary files included); a command becomes a skill folder whose
 * SKILL.md keeps only its description and body — its old frontmatter keys (for example the Claude
 * `allowed-tools` grant) are dropped, so copying grants no new permission and the skill still runs
 * through the normal engine approval path. A name an existing DSH skill already uses (in any scanned
 * root or its disabled sibling) is skipped, never overwritten. The sources stay put; completion is
 * recorded in [MARKER_NAME], so re-runs return at once. When no legacy root exists yet nothing is
 * written, so a rootfs restored later can still migrate on the next start. Only counts are logged.
 */
class LegacySkillsMigrator(
    private val filesDir: File,
    private val log: (String) -> Unit = {},
) {
    private enum class Outcome { COPIED, SKIPPED, INVALID, FAILED }

    private val legacySkillsRoot get() = File(filesDir, "rootfs/root/.claude/skills")
    private val legacyCommandsRoot get() = File(filesDir, "rootfs/root/.claude/commands")
    private val destRoot get() = File(filesDir, "home/.dsh/skills")
    private val markerFile get() = File(filesDir, MARKER_NAME)

    @Synchronized
    fun runOnce(): LegacyMigrationResult {
        val result = migrateAll()
        if (result != null) {
            log(
                "legacy skills migration: skills=${result.copiedSkills} commands=${result.copiedCommands} " +
                    "skipped=${result.skippedNames.size} invalid=${result.invalid} failed=${result.failed}",
            )
        }
        return result ?: LegacyMigrationResult()
    }

    /** Null when already done, when no legacy root exists yet, or when a root cannot be listed. */
    private fun migrateAll(): LegacyMigrationResult? {
        val hasSkills = legacySkillsRoot.isDirectory
        val hasCommands = legacyCommandsRoot.isDirectory
        val readable =
            (!hasSkills || legacySkillsRoot.listFiles() != null) &&
                (!hasCommands || legacyCommandsRoot.listFiles() != null)
        val absent = !hasSkills && !hasCommands
        if (markerFile.isFile || absent || !readable) return null
        val skillDirs =
            if (hasSkills) {
                legacySkillsRoot.listFiles { it.isDirectory }.orEmpty().sortedBy { it.name }
            } else {
                emptyList()
            }
        val commandFiles =
            if (hasCommands) {
                legacyCommandsRoot
                    .listFiles { it.isFile && it.extension.equals("md", ignoreCase = true) }
                    .orEmpty()
                    .sortedBy { it.name }
            } else {
                emptyList()
            }
        val skills = tally(skillDirs, ::migrateSkill) { it.name }
        val commands = tally(commandFiles, ::migrateCommand) { it.nameWithoutExtension }
        if (skills.failed + commands.failed == 0) mark()
        return LegacyMigrationResult(
            copiedSkills = skills.copied,
            copiedCommands = commands.copied,
            skippedNames = skills.skipped + commands.skipped,
            invalid = skills.invalid + commands.invalid,
            failed = skills.failed + commands.failed,
        )
    }

    private fun tally(
        files: List<File>,
        migrate: (File) -> Outcome,
        name: (File) -> String,
    ): Tally {
        var copied = 0
        var invalid = 0
        var failed = 0
        val skipped = mutableListOf<String>()
        for (file in files) {
            when (migrate(file)) {
                Outcome.COPIED -> copied++
                Outcome.SKIPPED -> skipped.add(name(file))
                Outcome.INVALID -> invalid++
                Outcome.FAILED -> failed++
            }
        }
        return Tally(copied, skipped, invalid, failed)
    }

    private fun migrateSkill(dir: File): Outcome {
        val root = runCatching { legacySkillsRoot.toPath().toRealPath() }.getOrNull()
        val boundary = runCatching { dir.toPath().toRealPath().toFile() }.getOrDefault(dir)
        val marker = File(dir, "SKILL.md")
        val valid =
            root != null && NAME.matches(dir.name) && inside(root.toFile(), dir) &&
                marker.isFile && inside(root.toFile(), marker)
        val target = File(destRoot, dir.name)
        return when {
            !valid -> Outcome.INVALID
            clashes(dir.name) -> Outcome.SKIPPED
            target.mkdirs() && copyTree(dir, target, boundary) -> Outcome.COPIED
            else -> {
                target.deleteRecursively()
                Outcome.FAILED
            }
        }
    }

    private fun migrateCommand(file: File): Outcome {
        val name = file.nameWithoutExtension
        val root = runCatching { legacyCommandsRoot.toPath().toRealPath() }.getOrNull()
        val valid = root != null && NAME.matches(name) && inside(root.toFile(), file)
        val target = File(destRoot, name)
        return when {
            !valid -> Outcome.INVALID
            clashes(name) -> Outcome.SKIPPED
            else -> {
                val text = runCatching { file.readText() }.getOrNull()
                val written =
                    text?.let { splitCommand(it, name) }?.let { (description, body) ->
                        target.mkdirs() &&
                            runCatching {
                                File(target, "SKILL.md").writeText(
                                    "---\nname: $name\ndescription: \"$description\"\n---\n\n$body\n",
                                )
                            }.isSuccess &&
                            File(target, "SKILL.md").isFile
                    } ?: false
                if (written) {
                    Outcome.COPIED
                } else {
                    target.deleteRecursively()
                    Outcome.FAILED
                }
            }
        }
    }

    private fun splitCommand(
        text: String,
        name: String,
    ): Pair<String, String> {
        val lines = text.lines()
        val closing =
            if (lines.firstOrNull()?.trim() == "---") {
                lines.drop(1).indexOfFirst { it.trim() == "---" }.takeIf { it >= 0 }?.plus(1)
            } else {
                null
            }
        val front = closing?.let { lines.subList(1, it) }.orEmpty()
        val body =
            (closing?.let { lines.drop(it + 1).joinToString("\n").trim() } ?: text.trim()).ifBlank { "# $name" }
        val fromFront =
            front.firstOrNull { it.trimStart().startsWith("description:") }
                ?.substringAfter("description:")?.trim()?.removeSurrounding("\"")?.removeSurrounding("'")
        val candidate =
            fromFront?.ifBlank { null }
                ?: body.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.trimStart('#', ' ', '-', '>')
        val description =
            (candidate.orEmpty().replace(Regex("\\s+"), " ").trim().take(MAX_DESCRIPTION))
                .replace("\\", "\\\\").replace("\"", "\\\"").ifBlank { name }
        return description to body
    }

    private fun copyTree(
        src: File,
        dst: File,
        boundary: File,
    ): Boolean =
        when {
            !inside(boundary, src) -> false
            src.isFile -> runCatching { src.copyTo(dst) }.isSuccess
            src.isDirectory -> {
                val children = src.listFiles()?.sortedBy { it.name }
                dst.mkdirs()
                children != null && children.all { copyTree(it, File(dst, it.name), boundary) }
            }
            else -> false
        }

    /** The roots [SkillShelf] scans plus their disabled siblings; an existing skill there always wins. */
    private fun clashes(name: String): Boolean {
        val roots =
            listOf(
                File(filesDir, "dsh-home/skills"),
                File(filesDir, "home/.dsh/skills"),
                File(filesDir, "home/.agents/skills"),
            )
        return roots.any { root ->
            File(root, name).exists() || File(File(root.parentFile, "skills-disabled"), name).exists()
        }
    }

    private fun inside(
        root: File,
        file: File,
    ): Boolean = runCatching { file.toPath().toRealPath().startsWith(root.toPath()) }.getOrDefault(false)

    private fun mark() {
        markerFile.parentFile?.mkdirs()
        val tmp = File.createTempFile(".legacy-skills", ".tmp", markerFile.parentFile)
        tmp.writeText("migrated-from-legacy-claude-skills\n")
        Files.move(tmp.toPath(), markerFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    companion object {
        const val MARKER_NAME = "legacy-skills-migrated"
        private const val MAX_DESCRIPTION = 200
        private val NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
    }
}
