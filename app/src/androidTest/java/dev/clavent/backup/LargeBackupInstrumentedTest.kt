package dev.clavent.backup

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import kotlin.random.Random

/**
 * A backup larger than the app's whole heap is written and opened with Android's own cipher, which keeps
 * a single GCM message in memory until its end (2026-12-23: the app died on the phone past 128 MB).
 */
class LargeBackupInstrumentedTest {
    private val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "large-backup")

    @After fun clean() {
        dir.deleteRecursively()
    }

    @Test fun aBackupLargerThanTheHeapComesBackWhole() {
        dir.mkdirs()
        val source = File(dir, "source.zip")
        val sealed = File(dir, "sealed.bin")
        val opened = File(dir, "opened.zip")
        val block = Random(7).nextBytes(BLOCK)
        source.outputStream().use { out -> repeat(BLOCKS) { out.write(block.also { b -> b[0] = it.toByte() }) } }
        val crypto = BackupCrypto(BackupCrypto.MIN_ITERATIONS)
        sealed.outputStream().use { out -> crypto.encrypt(source, "uzun-parola-1".toCharArray(), out) }
        sealed.inputStream().use { input -> crypto.decrypt(input, "uzun-parola-1".toCharArray(), opened) }
        assertEquals(source.length(), opened.length())
        assertEquals(sum(source), sum(opened))
    }

    private fun sum(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BLOCK)
        file.inputStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val BLOCK = 1 shl 20
        const val BLOCKS = 600
    }
}
