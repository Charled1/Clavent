package dev.clavent.selfadb

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

class KeyWrappingTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun fakeWrappingKey(): SecretKey {
        val generator = KeyGenerator.getInstance("AES")
        generator.init(256)
        return generator.generateKey()
    }

    private fun store(
        file: File,
        key: SecretKey = fakeWrappingKey(),
    ): WrappedAdbKeyStore = WrappedAdbKeyStore(file, WrappingKeyProvider { key })

    @Test fun `the pkcs8 round-trips through the wrapped file`() {
        val file = File(tmp.root, "self-adb/adb-key.bin")
        val pkcs8 = ByteArray(256) { (it * 3).toByte() }
        val key = fakeWrappingKey()
        store(file, key).write(pkcs8)
        assertTrue(file.isFile)
        assertArrayEquals(pkcs8, store(file, key).read())
    }

    @Test fun `the wrapped file does not contain the plain key and a wrong key cannot open it`() {
        val file = File(tmp.root, "adb-key.bin")
        val pkcs8 = "super-secret-pkcs8-bytes".toByteArray(Charsets.UTF_8)
        store(file, fakeWrappingKey()).write(pkcs8)
        assertFalse(file.readBytes().toString(Charsets.ISO_8859_1).contains("super-secret"))
        assertThrows(AdbKeyUnreadableException::class.java) {
            store(file, SecretKeySpec(ByteArray(32) { 9 }, "AES")).read()
        }
    }

    @Test fun `a missing key reads as null and clear removes the rest`() {
        val file = File(tmp.root, "adb-key.bin")
        val wrapped = store(file)
        assertNull(wrapped.read())
        wrapped.write(byteArrayOf(1, 2, 3))
        assertTrue(file.isFile)
        wrapped.clear()
        assertFalse(file.exists())
        assertNull(wrapped.read())
    }

    @Test fun `a truncated key file is unreadable instead of silently replaced`() {
        val file = File(tmp.root, "adb-key.bin")
        file.writeBytes(byteArrayOf(12, 1, 2))
        assertThrows(AdbKeyUnreadableException::class.java) { store(file).read() }
    }

    @Test fun `the key directory is the excluded self-adb root`() {
        assertEquals("self-adb", SelfAdbLink.KEY_DIR_NAME)
        assertEquals("adb-key.bin", SelfAdbLink.KEY_FILE_NAME)
    }

    private fun assertEquals(
        expected: String,
        actual: String,
    ) = org.junit.Assert.assertEquals(expected, actual)
}
