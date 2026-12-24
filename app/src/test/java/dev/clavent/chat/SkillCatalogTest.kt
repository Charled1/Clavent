package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class SkillCatalogTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var filesDir: File
    private lateinit var catalog: SkillCatalog

    @Before
    fun setUp() {
        filesDir = tmp.newFolder("files")
        catalog = SkillCatalog(filesDir)
    }

    @Test
    fun `missing roots are ignored`() {
        assertTrue(catalog.scan().isEmpty())
    }

    @Test
    fun `dsh scans all three skill roots`() {
        val embeddedRoot = File(filesDir, "dsh-home/skills")
        val nativeRoot = File(filesDir, "home/.dsh/skills")
        val agentsRoot = File(filesDir, "home/.agents/skills")
        val agents = directorySkill(agentsRoot, "agents")
        val embedded = directorySkill(embeddedRoot, "embedded")
        val native = directorySkill(nativeRoot, "native")

        assertEquals(
            listOf(
                SkillEntry("agents", agents),
                SkillEntry("embedded", embedded),
                SkillEntry("native", native),
            ),
            catalog.scan(),
        )
    }

    @Test
    fun `directory skills require an exact SKILL md file`() {
        val root = File(filesDir, "dsh-home/skills").apply { mkdirs() }
        val valid = directorySkill(root, "valid")
        File(root, "incomplete").mkdirs()
        File(root, "lowercase").mkdirs()
        File(File(root, "lowercase"), "skill.md").writeText("# lowercase\n")

        assertEquals(
            listOf(SkillEntry("valid", valid)),
            catalog.scan(),
        )
    }

    @Test
    fun `duplicate name keeps the lexicographically first path`() {
        val embeddedRoot = File(filesDir, "dsh-home/skills")
        val agentsRoot = File(filesDir, "home/.agents/skills")
        val nativeRoot = File(filesDir, "home/.dsh/skills")

        // Create the losing paths first so filesystem enumeration order cannot decide the winner.
        directorySkill(nativeRoot, "duplicate")
        directorySkill(agentsRoot, "duplicate")
        val winner = directorySkill(embeddedRoot, "duplicate")

        assertEquals(
            listOf(SkillEntry("duplicate", winner)),
            catalog.scan(),
        )
    }

    @Test
    fun `results sort by name`() {
        val root = File(filesDir, "dsh-home/skills")
        val zeta = directorySkill(root, "zeta")
        val alpha = directorySkill(root, "alpha")

        assertEquals(
            listOf(
                SkillEntry("alpha", alpha),
                SkillEntry("zeta", zeta),
            ),
            catalog.scan(),
        )
    }

    @Test
    fun `symlinks escaping a skill root are ignored`() {
        val root = File(filesDir, "dsh-home/skills").apply { mkdirs() }
        val inside = directorySkill(root, "inside")
        val outside = tmp.newFolder("outside")
        File(outside, "SKILL.md").writeText("# outside\n")
        directoryLink(File(root, "escaped"), outside)

        assertEquals(listOf(SkillEntry("inside", inside)), catalog.scan())
    }

    @Test
    fun `destinations are the dsh skill directories`() {
        assertEquals(File(filesDir, "dsh-home/skills"), catalog.destination())
        assertEquals(File(filesDir, "home/.dsh/skills"), catalog.writableDestination())
    }

    private fun directorySkill(
        root: File,
        name: String,
    ): File =
        File(root, name).apply {
            mkdirs()
            File(this, "SKILL.md").writeText("# $name\n")
        }

    private fun directoryLink(
        link: File,
        target: File,
    ) {
        val linked =
            try {
                Files.createSymbolicLink(link.toPath(), target.toPath())
                true
            } catch (e: Exception) {
                // Windows junctions escape the root too and do not require symlink privilege.
                System.getProperty("os.name").startsWith("Windows") &&
                    ProcessBuilder("cmd", "/c", "mklink", "/J", link.path, target.path)
                        .redirectErrorStream(true)
                        .start()
                        .waitFor() == 0
            }
        assumeTrue("host file system cannot create escaping directory links", linked)
    }
}
