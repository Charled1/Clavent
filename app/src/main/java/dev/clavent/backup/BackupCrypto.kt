package dev.clavent.backup

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * The encrypted container (ADR-0062): magic + iterations + salt + IV, then the zip under AES-256-GCM.
 * The tag is verified before [decrypt] returns, so a wrong password or a tampered file never leaves
 * plaintext behind. The header layout is the same in every format, and every older backup opens.
 *
 * Formats 1 and 2 are one GCM message. Android's cipher keeps such a message in memory until its end,
 * so a backup past 128 MB killed the app. Format 3 seals pieces of [CHUNK_BYTES]: each nonce is the
 * random start of the IV, the piece's number and whether it is the last one, and each piece also
 * signs the header. A cut, longer or reordered file therefore fails like a wrong password.
 */
class BackupCrypto(
    private val iterations: Int = DEFAULT_ITERATIONS,
    private val magic: ByteArray = MAGIC_BYTES_V3,
) {
    init {
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "PBKDF2 iterations out of range" }
        require(ALL_MAGICS.any { it.contentEquals(magic) }) { "unknown backup magic" }
    }

    fun encrypt(
        zipFile: File,
        password: CharArray,
        out: OutputStream,
    ) {
        val salt = ByteArray(SALT_BYTES).also { RANDOM.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { RANDOM.nextBytes(it) }
        val head = header(magic, iterations, salt, iv)
        val key = key(password, salt, iterations)
        out.write(head)
        zipFile.inputStream().use { input ->
            if (magic.contentEquals(MAGIC_BYTES_V3)) {
                pumpPieces(Cipher.ENCRYPT_MODE, key, iv, head, input, out)
            } else {
                pump(cipher(Cipher.ENCRYPT_MODE, key, iv), input, out)
            }
        }
        out.flush()
    }

    fun decrypt(
        input: InputStream,
        password: CharArray,
        outZip: File,
    ) {
        val head = checkedHeader(input)
        val key = key(password, head.salt, head.iterations)
        try {
            outZip.outputStream().use { out ->
                if (head.magic.contentEquals(MAGIC_BYTES_V3)) {
                    val signed = header(head.magic, head.iterations, head.salt, head.iv)
                    pumpPieces(Cipher.DECRYPT_MODE, key, head.iv, signed, input, out)
                } else {
                    pump(cipher(Cipher.DECRYPT_MODE, key, head.iv), input, out)
                }
            }
        } catch (e: GeneralSecurityException) {
            outZip.delete()
            throw BackupException(BackupFailure.WRONG_PASSWORD_OR_CORRUPT, "backup tag check failed", e)
        }
    }

    private fun checkedHeader(input: InputStream): HeaderParts {
        val head = readHeader(input)
        if (ALL_MAGICS.none { it.contentEquals(head.magic) }) {
            invalid(BackupFailure.UNSUPPORTED_FORMAT, "unrecognized backup header")
        }
        if (head.iterations !in MIN_ITERATIONS..MAX_ITERATIONS) {
            invalid(BackupFailure.INVALID_ARCHIVE, "iteration count out of range")
        }
        return head
    }

    private fun key(
        password: CharArray,
        salt: ByteArray,
        rounds: Int,
    ): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, rounds, KEY_BITS)
        val keyBytes =
            try {
                SecretKeyFactory.getInstance(KDF_ALGORITHM).generateSecret(spec).encoded
            } finally {
                spec.clearPassword()
            }
        return SecretKeySpec(keyBytes, KEY_ALGORITHM).also { keyBytes.fill(0) }
    }

    private fun cipher(
        mode: Int,
        key: SecretKeySpec,
        iv: ByteArray,
    ): Cipher = Cipher.getInstance(TRANSFORM).apply { init(mode, key, GCMParameterSpec(TAG_BITS, iv)) }

    /** Format 3. One piece is read ahead: only the file's end tells which piece is the last. */
    private fun pumpPieces(
        mode: Int,
        key: SecretKeySpec,
        iv: ByteArray,
        head: ByteArray,
        input: InputStream,
        out: OutputStream,
    ) {
        val size = if (mode == Cipher.ENCRYPT_MODE) CHUNK_BYTES else CHUNK_BYTES + TAG_BITS / Byte.SIZE_BITS
        var piece = ByteArray(size)
        var next = ByteArray(size)
        var filled = fill(input, piece)
        var number = 0
        while (true) {
            val ahead = if (filled < size) 0 else fill(input, next)
            val last = ahead == 0
            val nonce = ByteBuffer.allocate(IV_BYTES).put(iv, 0, PREFIX_BYTES).putInt(number++).put(if (last) 1 else 0)
            val cipher = cipher(mode, key, nonce.array())
            cipher.updateAAD(head)
            out.write(cipher.doFinal(piece, 0, filled))
            if (last) return
            piece = next.also { next = piece }
            filled = ahead
        }
    }

    /** Reads until [buffer] is full or the stream ends; a provider's stream may hand out less at a time. */
    private fun fill(
        input: InputStream,
        buffer: ByteArray,
    ): Int {
        var read = 0
        while (read < buffer.size) {
            val step = input.read(buffer, read, buffer.size - read)
            if (step < 0) break
            read += step
        }
        return read
    }

    private fun pump(
        cipher: Cipher,
        input: InputStream,
        out: OutputStream,
    ) {
        val buffer = ByteArray(BUFFER_BYTES)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read > 0) cipher.update(buffer, 0, read)?.let { chunk -> out.write(chunk) }
        }
        out.write(cipher.doFinal())
    }

    private fun header(
        magic: ByteArray,
        iterations: Int,
        salt: ByteArray,
        iv: ByteArray,
    ): ByteArray =
        ByteBuffer.allocate(magic.size + INT_BYTES + salt.size + iv.size)
            .put(magic)
            .putInt(iterations)
            .put(salt)
            .put(iv)
            .array()

    private fun readHeader(input: InputStream): HeaderParts {
        val head = readExactly(input, HEADER_BYTES)
        val bytes = ByteBuffer.wrap(head)
        val magic = ByteArray(MAGIC_BYTES_V2.size).also { bytes.get(it) }
        val rounds = bytes.int
        val salt = ByteArray(SALT_BYTES).also { bytes.get(it) }
        val iv = ByteArray(IV_BYTES).also { bytes.get(it) }
        return HeaderParts(magic, rounds, salt, iv)
    }

    private fun readExactly(
        input: InputStream,
        count: Int,
    ): ByteArray {
        val bytes = ByteArray(count)
        var read = 0
        while (read < count) {
            val step = input.read(bytes, read, count - read)
            if (step < 0) invalid(BackupFailure.INVALID_ARCHIVE, "backup file is truncated")
            read += step
        }
        return bytes
    }

    private data class HeaderParts(
        val magic: ByteArray,
        val iterations: Int,
        val salt: ByteArray,
        val iv: ByteArray,
    )

    companion object {
        const val DEFAULT_ITERATIONS = 600_000
        const val MIN_ITERATIONS = 210_000
        const val MAX_ITERATIONS = 5_000_000
        const val SALT_BYTES = 16
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        const val KEY_BITS = 256
        const val BUFFER_BYTES = 8192
        const val INT_BYTES = 4
        const val HEADER_BYTES = 40

        /** One sealed piece of format 3; the last may be shorter. */
        const val CHUNK_BYTES = 1 shl 20

        /** How much of the IV is random in format 3; the piece's number and the last mark fill the rest. */
        private const val PREFIX_BYTES = 7
        private const val MAGIC_TEXT_V1 = "ORIONBK1"
        private const val MAGIC_TEXT_V2 = "ORIONBK2"
        private const val MAGIC_TEXT_V3 = "CLAVENT3"
        private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
        private const val KEY_ALGORITHM = "AES"
        private const val TRANSFORM = "AES/GCM/NoPadding"
        internal val MAGIC_BYTES_V1 = MAGIC_TEXT_V1.toByteArray(Charsets.US_ASCII)
        internal val MAGIC_BYTES_V2 = MAGIC_TEXT_V2.toByteArray(Charsets.US_ASCII)
        internal val MAGIC_BYTES_V3 = MAGIC_TEXT_V3.toByteArray(Charsets.US_ASCII)
        private val ALL_MAGICS = listOf(MAGIC_BYTES_V1, MAGIC_BYTES_V2, MAGIC_BYTES_V3)
        private val RANDOM = SecureRandom()
    }
}

private fun invalid(
    failure: BackupFailure,
    message: String,
): Nothing = throw BackupException(failure, message)
