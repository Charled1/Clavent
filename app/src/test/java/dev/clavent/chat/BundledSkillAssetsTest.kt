package dev.clavent.chat

import dev.clavent.policy.AutoPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The shipped starter skills parse through the real importer and only name registered tools. */
class BundledSkillAssetsTest {
    private val dir = File("src/main/assets/skill-library")
    private val classified = AutoPolicy.AUTO_OK + AutoPolicy.CARD_REQUIRED

    @Test fun `every bundled starter skill parses through SkillImport and names only registered tools`() {
        val files = dir.listFiles { f -> f.extension == "md" }.orEmpty().sortedBy { it.name }
        assertEquals(
            listOf("bildirim-ayiklama", "fatura-kontrolu", "mesaj-taslagi", "sabah-ozeti"),
            files.map { it.nameWithoutExtension },
        )
        files.forEach { file ->
            val result = SkillImport.parse(file.readBytes())
            assertTrue("${file.name} rejected: $result", result is SkillImport.Result.Ok)
            val preview = (result as SkillImport.Result.Ok).preview
            assertEquals(file.nameWithoutExtension, preview.name)
            assertTrue("${file.name} has a shell warning", SkillImport.Warning.SHELL_MENTION !in preview.warnings)
            val tools = SkillTools.extract(preview.body)
            assertTrue("${file.name} declares no tools", tools.isNotEmpty())
            val unknown = tools.filter { it !in classified }
            assertTrue("${file.name} names unregistered tools: $unknown", unknown.isEmpty())
            assertTrue(
                "${file.name} is a known bundled name",
                preview.name in SkillLibrary.BUNDLED_STARTER_NAMES,
            )
        }
    }
}
