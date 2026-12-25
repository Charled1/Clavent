package dev.clavent.futures

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

enum class SkillInstallResult { INSTALLED, UPDATED, UNCHANGED }

object SkillInstaller {
    const val FUTURES_SKILL_NAME = "vadeli-analiz"

    private val SKILL_NAME = Regex("^[A-Za-z0-9][A-Za-z0-9_-]*$")

    fun file(home: File): File = file(home, FUTURES_SKILL_NAME)

    fun file(
        home: File,
        skillName: String,
    ): File {
        requireSkillName(skillName)
        return File(home, ".dsh/skills/$skillName/SKILL.md")
    }

    fun install(
        home: File,
        content: String,
    ): SkillInstallResult = install(home, content, FUTURES_SKILL_NAME)

    fun install(
        home: File,
        content: String,
        skillName: String,
    ): SkillInstallResult {
        requireSkillName(skillName)
        // Turned off on the MCP and skills page: keep it off, update the disabled copy (İş 5).
        val disabled = File(home, ".dsh/skills-disabled/$skillName/SKILL.md")
        val target = if (disabled.parentFile?.isDirectory == true) disabled else file(home, skillName)
        if (target.isFile && target.readText() == content) return SkillInstallResult.UNCHANGED
        val existed = target.isFile
        target.parentFile?.mkdirs()
        val temporary = File(target.parentFile, "${target.name}.tmp")
        temporary.writeText(content)
        try {
            Files.move(
                temporary.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        return if (existed) SkillInstallResult.UPDATED else SkillInstallResult.INSTALLED
    }

    private fun requireSkillName(skillName: String) {
        require(SKILL_NAME.matches(skillName)) { "invalid skill name" }
    }
}
