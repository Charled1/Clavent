package dev.clavent.chat

import dev.clavent.mcp.Risk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Skill library: tool extraction, highest-risk computation, unknown-tool blocking, source records, bundled seeding. */
class SkillLibraryTest {
    private val files = Files.createTempDirectory("skill-library").toFile()
    private val risks =
        mapOf(
            "notif_read" to Risk.READ,
            "budget_status" to Risk.WRITE,
            "memory_save" to Risk.SENSITIVE,
            "notif_reply" to Risk.WRITE,
            "android_shell" to Risk.DANGEROUS,
        )

    @Test fun `tools are read from backticks, phone prefixes and a tools front-matter line`() {
        val body =
            """
            # Sabah

            Önce `notif_read` çağır, sonra `mcp__phone__budget_status` ve tekrar `notif_read`.
            """.trimIndent()
        val text = "---\nname: sabah\ndescription: d\ntools: memory_save, notif_reply\n---\n\n$body"
        assertEquals(
            listOf("memory_save", "notif_reply", "notif_read", "budget_status"),
            SkillTools.extract(text),
        )
    }

    @Test fun `the highest tool risk wins and card-required tools are flagged`() {
        val assessed = SkillTools.assess("`notif_read` sonra `memory_save` sonra `budget_status`", risks::get)
        assertEquals(Risk.SENSITIVE, assessed.risk)
        assertTrue(assessed.canEnable)
        assertEquals(listOf("memory_save"), assessed.tools.filter { it.cardRequired }.map { it.name })
        assertEquals(Risk.DANGEROUS, SkillTools.assess("`android_shell`", risks::get).risk)
        assertEquals(Risk.READ, SkillTools.assess("araç yok, düz metin", risks::get).risk)
        assertTrue(SkillTools.assess("araç yok", risks::get).canEnable)
    }

    @Test fun `an unknown tool blocks enabling and is named`() {
        val assessed = SkillTools.assess("`notif_read` ve `gizli_arac` çağır", risks::get)
        assertFalse(assessed.canEnable)
        assertEquals(listOf("gizli_arac"), assessed.unknownTools)
        assertFalse(assessed.tools.first { it.name == "gizli_arac" }.known)
        assertTrue(assessed.tools.first { it.name == "notif_read" }.known)
    }

    @Test fun `a classified tool counts as known even before the live registry is built`() {
        val assessed =
            SkillTools.assess(
                "`budget_recurring`",
                riskOf = { null },
                known = { it == "budget_recurring" },
            )
        assertTrue(assessed.canEnable)
        assertTrue(assessed.tools.single().known)
        assertEquals(null, assessed.tools.single().risk)
    }

    private fun preview(
        name: String,
        body: String = "1. `notif_read` çağır.",
    ): SkillImport.Preview =
        (
            SkillImport.parse(
                "---\nname: $name\ndescription: $name açıklaması\n---\n\n$body\n".toByteArray(),
            ) as SkillImport.Result.Ok
        ).preview

    @Test fun `bundled seeding lands drafts once and never resurrects a deleted one`() {
        val store = SkillLibraryStore(files)
        val drafts = SkillDrafts(files)
        val seeded = store.seedBundled(listOf(preview("sabah-ozeti")), drafts, installedNames = emptySet())
        assertEquals(listOf("sabah-ozeti"), seeded)
        assertEquals(SkillSource.BUNDLED, store.sourceOf("sabah-ozeti"))
        assertTrue(drafts.list().any { it.name == "sabah-ozeti" })
        assertTrue(drafts.delete("sabah-ozeti"))
        val again = store.seedBundled(listOf(preview("sabah-ozeti")), drafts, installedNames = emptySet())
        assertTrue(again.isEmpty())
        assertTrue(drafts.list().isEmpty())
    }

    @Test fun `bundled seeding skips a name the user already installed or drafted`() {
        val store = SkillLibraryStore(files)
        val drafts = SkillDrafts(files)
        drafts.save("fatura-kontrolu", "kullanıcının taslağı", "1. `budget_status` bak.")
        val seeded =
            store.seedBundled(
                listOf(preview("fatura-kontrolu"), preview("sabah-ozeti")),
                drafts,
                installedNames = setOf("sabah-ozeti"),
            )
        assertTrue(seeded.isEmpty())
        assertEquals("kullanıcının taslağı", drafts.list().single().description)
        assertEquals(SkillSource.PROPOSED, store.sourceOf("fatura-kontrolu"))
    }

    @Test fun `draft saves record their source and library items carry it`() {
        val drafts = SkillDrafts(files)
        drafts.save("oneri", "ajan önerisi", "1. `notif_read` oku.", SkillSource.PROPOSED)
        val items = SkillLibrary.items(files, risks::get)
        val item = items.single { it.name == "oneri" }
        assertEquals(SkillSource.PROPOSED, item.source)
        assertEquals(SkillLibraryState.DRAFT, item.state)
        assertEquals(listOf("notif_read"), item.tools.map { it.name })
        assertEquals(Risk.READ, item.risk)
        assertTrue(item.canEnable)
    }

    @Test fun `an installed skill with an unknown tool cannot be enabled through the library`() {
        val dir = File(files, "home/.dsh/skills-disabled/gizli").apply { mkdirs() }
        File(dir, "SKILL.md").writeText(
            "---\nname: gizli\ndescription: Gizli iş\n---\n\n1. `gizli_arac` çağır.\n",
        )
        val item = SkillLibrary.items(files, risks::get).single { it.name == "gizli" }
        assertEquals(SkillLibraryState.DISABLED, item.state)
        assertFalse(item.canEnable)
        assertEquals(listOf("gizli_arac"), item.unknownTools)
    }
}
