package dev.clavent.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream

class BackupCryptoTest {
    @get:Rule val tmp = TemporaryFolder()

    private val crypto = BackupCrypto(BackupCrypto.MIN_ITERATIONS)
    private val password = "dogru-parola-1".toCharArray()

    private fun zipFile(content: String): File = File(tmp.root, "payload.zip").apply { writeText(content) }

    private fun encrypt(content: String): ByteArray =
        ByteArrayOutputStream().also { out ->
            crypto.encrypt(zipFile(content), password, out)
        }.toByteArray()

    @Test fun roundTripRestoresExactBytes() {
        val out = File(tmp.root, "out.zip")
        crypto.decrypt(encrypt("zip-icerigi").inputStream(), password, out)
        assertEquals("zip-icerigi", out.readText())
    }

    @Test fun wrongPasswordFailsTagCheck() {
        val failure =
            assertThrows(BackupException::class.java) {
                crypto.decrypt(
                    encrypt("zip-icerigi").inputStream(),
                    "yanlis-parola".toCharArray(),
                    File(tmp.root, "out.zip"),
                )
            }
        assertEquals(BackupFailure.WRONG_PASSWORD_OR_CORRUPT, failure.failure)
    }

    @Test fun tamperedCiphertextFailsTagCheckAndLeavesNoPlaintext() {
        val tampered = encrypt("zip-icerigi")
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex] + 1).toByte()
        val out = File(tmp.root, "out.zip")
        assertThrows(BackupException::class.java) {
            crypto.decrypt(tampered.inputStream(), password, out)
        }
        assertFalse("plaintext must not survive a tag failure", out.exists())
    }

    @Test fun saltAndIvAreRandomPerEncryption() {
        val first = encrypt("zip-icerigi")
        val second = encrypt("zip-icerigi")
        assertFalse(first.contentEquals(second))
        val firstSalt = first.copyOfRange(SALT_OFFSET, HEADER_END)
        val secondSalt = second.copyOfRange(SALT_OFFSET, HEADER_END)
        assertFalse(firstSalt.contentEquals(secondSalt))
    }

    @Test fun iterationsBelowMinimumAreRefused() {
        assertThrows(IllegalArgumentException::class.java) { BackupCrypto(BACKUP_MINUS_ONE) }
    }

    @Test fun headerCarriesConfiguredIterations() {
        val encrypted = encrypt("zip-icerigi")
        val stored = encrypted.slice(IntRange(ITERATIONS_OFFSET, ITERATIONS_OFFSET + 3))
        val value = stored.fold(0) { acc, byte -> (acc shl BITS_PER_BYTE) or (byte.toInt() and BYTE_MASK) }
        assertEquals(BackupCrypto.MIN_ITERATIONS, value)
    }

    @Test fun newContainerCarriesTheV3MagicAndOldOnesStillOpen() {
        val encrypted = encrypt("zip-icerigi")
        assertEquals("CLAVENT3", encrypted.copyOfRange(0, MAGIC_BYTES).toString(Charsets.US_ASCII))
        for ((magic, name) in listOf(BackupCrypto.MAGIC_BYTES_V1 to "ORIONBK1", BackupCrypto.MAGIC_BYTES_V2 to "ORIONBK2")) {
            val oldFormat =
                ByteArrayOutputStream().also { out ->
                    BackupCrypto(BackupCrypto.MIN_ITERATIONS, magic).encrypt(zipFile("eski-zip"), password, out)
                }.toByteArray()
            assertEquals(name, oldFormat.copyOfRange(0, MAGIC_BYTES).toString(Charsets.US_ASCII))
            val out = File(tmp.root, "old.zip")
            crypto.decrypt(oldFormat.inputStream(), password, out)
            assertEquals("eski-zip", out.readText())
        }
    }

    private fun payload(size: Int) = ByteArray(size) { (it * 31 + it / CHUNK).toByte() }

    private fun sealed(bytes: ByteArray): ByteArray {
        val source = File(tmp.root, "payload.zip").apply { writeBytes(bytes) }
        return ByteArrayOutputStream().also { out -> crypto.encrypt(source, password, out) }.toByteArray()
    }

    private fun assertRefused(bytes: ByteArray) {
        val out = File(tmp.root, "refused.zip")
        val failure = assertThrows(BackupException::class.java) { crypto.decrypt(bytes.inputStream(), password, out) }
        assertEquals(BackupFailure.WRONG_PASSWORD_OR_CORRUPT, failure.failure)
        assertFalse("plaintext must not survive a tag failure", out.exists())
    }

    @Test fun everySizeAroundAPieceBorderComesBackWhole() {
        for (size in listOf(0, 1, CHUNK - 1, CHUNK, CHUNK + 1, 3 * CHUNK, 3 * CHUNK + 5)) {
            val out = File(tmp.root, "sized.zip")
            crypto.decrypt(sealed(payload(size)).inputStream(), password, out)
            assertArrayEquals("size $size", payload(size), out.readBytes())
        }
    }

    @Test fun aCutLongerOrReorderedBackupIsRefused() {
        val whole = sealed(payload(3 * CHUNK))
        val piece = CHUNK + TAG
        val head = whole.copyOfRange(0, BackupCrypto.HEADER_BYTES)
        val pieces = (0 until 3).map { whole.copyOfRange(head.size + it * piece, head.size + (it + 1) * piece) }
        assertEquals("three pieces and nothing else", whole.size, head.size + 3 * piece)
        assertRefused(head)
        assertRefused(head + pieces[0] + pieces[1])
        assertRefused(head + pieces[1] + pieces[0] + pieces[2])
        assertRefused(head + pieces[0] + pieces[2])
        assertRefused(whole + byteArrayOf(0))
        assertRefused(whole + pieces[2])
    }

    @Test fun aChangedHeaderIsRefused() {
        val changed = sealed(payload(10))
        val lastHeaderByte = BackupCrypto.HEADER_BYTES - 1
        changed[lastHeaderByte] = (changed[lastHeaderByte] + 1).toByte()
        assertRefused(changed)
    }

    /** 2026-12-23, on the phone: the cipher kept the whole backup in memory, and past 128 MB the app died with a 40 byte file. */
    @Test fun nothingIsHeldBackUntilTheEnd() {
        val source = File(tmp.root, "payload.zip").apply { writeBytes(payload(4 * CHUNK)) }
        val largest =
            object : OutputStream() {
                var bytes = 0

                override fun write(b: Int) = Unit

                override fun write(
                    b: ByteArray,
                    off: Int,
                    len: Int,
                ) {
                    bytes = maxOf(bytes, len)
                }
            }
        crypto.encrypt(source, password, largest)
        assertEquals(CHUNK + TAG, largest.bytes)
    }

    @Test fun decryptedBytesMatchOriginalDirectly() {
        val original = byteArrayOf(0, 1, 2, 3, -1, -128)
        val source = File(tmp.root, "payload.zip").apply { writeBytes(original) }
        val again =
            ByteArrayOutputStream().also { out -> crypto.encrypt(source, password, out) }.toByteArray()
        val file = File(tmp.root, "direct.zip")
        crypto.decrypt(again.inputStream(), password, file)
        assertArrayEquals(original, file.readBytes())
    }

    private companion object {
        const val BACKUP_MINUS_ONE = BackupCrypto.MIN_ITERATIONS - 1
        const val SALT_OFFSET = 12
        const val HEADER_END = 28
        const val ITERATIONS_OFFSET = 8
        const val MAGIC_BYTES = 8
        const val CHUNK = BackupCrypto.CHUNK_BYTES
        const val TAG = BackupCrypto.TAG_BITS / 8
        const val BITS_PER_BYTE = 8
        const val BYTE_MASK = 0xff
    }
}
