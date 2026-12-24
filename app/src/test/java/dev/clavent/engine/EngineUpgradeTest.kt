package dev.clavent.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Update safety (docs/update-safety.md): the engine bundles are keyed by the first 16 hex chars of
 * `engine.sha256`, not by the app versionCode. A new engine build therefore re-extracts into its own
 * directory and the old build dir goes away, while user engine data in the sibling `dsh-home`/`home`
 * roots (sessions, skills, config) is never touched by the installer. An app-only bump whose engine
 * zip is unchanged must not re-extract at all.
 */
class EngineUpgradeTest {
    @get:Rule val tmp = TemporaryFolder()

    private val essentials = listOf("main.mjs", "guard/index.js")
    private val oldSha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    private val newSha = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"

    private fun zip(mainBody: String): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            z.putNextEntry(ZipEntry("main.mjs"))
            z.write(mainBody.toByteArray())
            z.closeEntry()
            z.putNextEntry(ZipEntry("guard/index.js"))
            z.write("guard".toByteArray())
            z.closeEntry()
        }
        return bos.toByteArray()
    }

    private class Opener(private val zipBytes: ByteArray, private val sha: String) {
        var zipOpens = 0

        fun open(name: String): InputStream =
            when (name) {
                "engine.sha256" -> ByteArrayInputStream("$sha\n".toByteArray())
                "engine.zip" -> {
                    zipOpens++
                    ByteArrayInputStream(zipBytes)
                }
                else -> error("unexpected asset $name")
            }
    }

    @Test fun upgradingTheEngineReextractsAndKeepsUserEngineData() {
        val files = tmp.newFolder("files")
        val sessionFile =
            File(files, "dsh-home/sessions/chat-1/state.json").apply {
                parentFile?.mkdirs()
                writeText("user-session")
            }
        val skillFile =
            File(files, "dsh-home/skills/mine/SKILL.md").apply {
                parentFile?.mkdirs()
                writeText("user-skill")
            }
        val homeState =
            File(files, "home/.dsh/state.json").apply {
                parentFile?.mkdirs()
                writeText("user-home")
            }
        val oldOpener = Opener(zip("old-build"), oldSha)
        val oldDir = EngineInstaller(oldOpener::open, files, essentials).install()
        assertEquals("old-build", File(oldDir, "main.mjs").readText())

        val newOpener = Opener(zip("new-build"), newSha)
        val newDir = EngineInstaller(newOpener::open, files, essentials).install()

        assertEquals(1, newOpener.zipOpens)
        assertEquals(File(files, "engine/${newSha.take(16)}"), newDir)
        assertEquals("new-build", File(newDir, "main.mjs").readText())
        assertFalse("the old build dir is removed once the new one is in place", oldDir.exists())
        assertEquals(setOf(newSha.take(16)), File(files, "engine").listFiles().orEmpty().map { it.name }.toSet())
        assertEquals("user-session", sessionFile.readText())
        assertEquals("user-skill", skillFile.readText())
        assertEquals("user-home", homeState.readText())
    }

    @Test fun anUnchangedEngineZipIsNotReextractedAfterAnAppOnlyUpdate() {
        val files = tmp.newFolder("files")
        val first = Opener(zip("same-build"), oldSha)
        val dir = EngineInstaller(first::open, files, essentials).install()

        // The app shipped again (new versionCode) but engine.sha256 is unchanged: the installer must
        // trust the marked install and never open the zip, whatever bytes a different build would carry.
        val second = Opener(zip("impostor-build"), oldSha)
        val again = EngineInstaller(second::open, files, essentials).install()

        assertEquals(dir, again)
        assertEquals(0, second.zipOpens)
        assertEquals("same-build", File(again, "main.mjs").readText())
        assertTrue(File(again, ".installed").exists())
    }
}
