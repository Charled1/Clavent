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
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class EngineInstallerTest {
    @get:Rule val tmp = TemporaryFolder()

    private val sha = "0123456789abcdef0123456789abcdef"

    private fun zip(vararg entries: Pair<String, String>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            entries.forEach { (name, body) ->
                z.putNextEntry(ZipEntry(name))
                z.write(body.toByteArray())
                z.closeEntry()
            }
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

    @Test fun installsOnceAndMarks() {
        val o = Opener(zip("a/b.txt" to "hi"), sha)
        val files = tmp.newFolder("files")
        val dir = EngineInstaller(o::open, files).install()
        assertEquals(File(files, "engine/0123456789abcdef"), dir)
        assertEquals("hi", File(dir, "a/b.txt").readText())
        assertTrue(File(dir, ".installed").exists())
        EngineInstaller(o::open, files).install()
        assertEquals(1, o.zipOpens)
    }

    @Test fun oldVersionDirsAreDeleted() {
        val files = tmp.newFolder("files")
        val old = File(files, "engine/ffffffffffffffff").apply { mkdirs() }
        File(old, "x").writeText("old")
        val o = Opener(zip("n.txt" to "new"), sha)
        EngineInstaller(o::open, files).install()
        assertFalse(old.exists())
    }

    @Test fun halfExtractedDirIsRedone() {
        val files = tmp.newFolder("files")
        val half = File(files, "engine/0123456789abcdef").apply { mkdirs() }
        File(half, "stale.txt").writeText("junk")
        val o = Opener(zip("n.txt" to "new"), sha)
        val dir = EngineInstaller(o::open, files).install()
        assertEquals(1, o.zipOpens)
        assertFalse(File(dir, "stale.txt").exists())
        assertEquals("new", File(dir, "n.txt").readText())
        assertTrue(File(dir, ".installed").exists())
    }

    @Test fun zipSlipEntryIsRejected() {
        val files = tmp.newFolder("files")
        val o = Opener(zip("../x" to "evil"), sha)
        val failed = runCatching { EngineInstaller(o::open, files).install() }.isFailure
        assertTrue(failed)
        assertFalse(File(files, "engine/x").exists())
        assertFalse(File(files, "x").exists())
        assertFalse(File(files, "engine/0123456789abcdef/.installed").exists())
    }

    @Test fun concurrentInstallsExtractOnce() {
        val o = Opener(zip("a/b.txt" to "hi"), sha)
        val files = tmp.newFolder("files")
        val dirs = CopyOnWriteArrayList<File>()
        val threads = List(4) { Thread { dirs += EngineInstaller(o::open, files).installExclusive() } }
        threads.forEach { it.start() }
        threads.forEach { it.join(10_000) }
        assertEquals(4, dirs.size)
        assertEquals(1, dirs.toSet().size)
        assertEquals(1, o.zipOpens)
        assertTrue(File(dirs.first(), "a/b.txt").exists())
    }
}

/** E7 (spec 2026-11-28-engine-recovery-design): install order, self-check, readable errors, invalidate. */
class EngineRecoveryTest {
    @get:Rule val tmp = TemporaryFolder()

    private val sha = "0123456789abcdef0123456789abcdef"
    private val essentials = listOf("main.mjs", "guard/index.js")

    private fun zip(vararg names: String): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            names.forEach {
                z.putNextEntry(ZipEntry(it))
                z.write("x".toByteArray())
                z.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    private fun opener(
        bytes: () -> InputStream,
        s: String = sha,
    ): (String) -> InputStream = { n -> if (n == "engine.sha256") ByteArrayInputStream("$s\n".toByteArray()) else bytes() }

    private fun good() = zip("main.mjs", "guard/index.js")

    @Test fun aFailedExtractKeepsTheOldVersion() {
        val files = tmp.newFolder("files")
        val old = File(files, "engine/ffffffffffffffff").apply { mkdirs() }
        File(old, ".installed").writeText("ffff")
        val broken = {
            object : InputStream() {
                override fun read(): Int = throw IOException("No space left on device")
            }
        }
        val e = runCatching { EngineInstaller(opener(broken), files, essentials).install() }.exceptionOrNull()
        assertEquals(EngineInstallError.Kind.NO_SPACE, (e as EngineInstallError).kind)
        assertTrue(File(old, ".installed").exists())
    }

    @Test fun aGoodInstallRemovesOtherVersionsAndLeftovers() {
        val files = tmp.newFolder("files")
        val old = File(files, "engine/ffffffffffffffff").apply { mkdirs() }
        val left = File(files, "engine/.tmp-eeee").apply { mkdirs() }
        val g = good()
        val dir = EngineInstaller(opener({ ByteArrayInputStream(g) }), files, essentials).install()
        assertTrue(File(dir, "main.mjs").exists())
        assertFalse(old.exists())
        assertFalse(left.exists())
    }

    @Test fun aMissingEssentialIsReinstalledOnce() {
        val files = tmp.newFolder("files")
        val g = good()
        var opens = 0
        val inst =
            EngineInstaller(
                opener({
                    opens++
                    ByteArrayInputStream(g)
                }),
                files,
                essentials,
            )
        val dir = inst.install()
        File(dir, "guard/index.js").delete()
        inst.install()
        assertTrue(File(dir, "guard/index.js").exists())
        assertEquals(2, opens)
    }

    @Test fun aPackageWithoutEssentialsIsDamaged() {
        val files = tmp.newFolder("files")
        val bad = zip("main.mjs")
        val e = runCatching { EngineInstaller(opener({ ByteArrayInputStream(bad) }), files, essentials).install() }.exceptionOrNull()
        assertEquals(EngineInstallError.Kind.DAMAGED, (e as EngineInstallError).kind)
    }

    @Test fun invalidateForcesAFreshInstall() {
        val files = tmp.newFolder("files")
        val g = good()
        var opens = 0
        val inst =
            EngineInstaller(
                opener({
                    opens++
                    ByteArrayInputStream(g)
                }),
                files,
                essentials,
            )
        inst.install()
        inst.invalidate()
        inst.installExclusive()
        assertEquals(2, opens)
    }

    @Test fun productionChecksTheRealEntryAndGuard() {
        assertTrue(EngineFiles.ESSENTIALS.contains(EngineEnv.ENTRY))
        assertTrue(EngineFiles.ESSENTIALS.contains(EngineEnv.PRELOAD))
        assertTrue(EngineFiles.ESSENTIALS.any { it.endsWith("plugin-guard/index.js") })
        val launch = File("../engine/src/main/java/dev/clavent/engine/EngineLaunch.kt").readText()
        assertTrue(launch.contains("EngineFiles.ESSENTIALS"))
    }
}
