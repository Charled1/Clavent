package dev.clavent.selfadb

import java.io.DataInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One adb transport packet: a 24-byte little-endian header (command, args, length, checksum, magic) plus data. */
class AdbMessage(
    val command: Int,
    val arg0: Int,
    val arg1: Int,
    val data: ByteArray = EMPTY,
) {
    fun encode(): ByteArray {
        val buffer = ByteBuffer.allocate(HEADER_SIZE + data.size).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(command)
        buffer.putInt(arg0)
        buffer.putInt(arg1)
        buffer.putInt(data.size)
        buffer.putInt(checksum(data))
        buffer.putInt(command.inv())
        buffer.put(data)
        return buffer.array()
    }

    override fun toString(): String = "${commandName(command)}($arg0, $arg1, ${data.size} bytes)"

    companion object {
        private val EMPTY = ByteArray(0)

        const val CNXN = 0x4e584e43
        const val AUTH = 0x48545541
        const val OPEN = 0x4e45504f
        const val OKAY = 0x59414b4f
        const val CLSE = 0x45534c43
        const val WRTE = 0x45545257
        const val STLS = 0x534c5453

        const val VERSION = 0x01000001
        const val VERSION_SKIP_CHECKSUM = 0x01000001
        const val STLS_VERSION = 0x01000000
        const val MAX_PAYLOAD = 1024 * 1024
        const val HEADER_SIZE = 24

        private const val BYTE_MASK = 0xff
        private const val BYTE_SHIFT = 8
        private const val COMMAND_SIZE = 4

        fun checksum(data: ByteArray): Int {
            var sum = 0
            for (byte in data) sum += byte.toInt() and BYTE_MASK
            return sum
        }

        fun commandName(command: Int): String {
            val letters =
                ByteArray(COMMAND_SIZE) { (command ushr (BYTE_SHIFT * it)).toByte() }.toString(Charsets.US_ASCII)
            return if (letters.all { it in 'A'..'Z' }) letters else "0x%08x".format(command)
        }

        private fun badPacket(message: String): Nothing = throw IOException(message)

        /**
         * Reads one packet; returns null at a clean end of stream before a header and throws IOException on a
         * malformed header, an oversized payload, or (when [verifyChecksum]) a corrupt one.
         */
        fun read(
            input: DataInputStream,
            maxData: Int = MAX_PAYLOAD,
            verifyChecksum: Boolean = false,
        ): AdbMessage? {
            val header = ByteArray(HEADER_SIZE)
            val firstByte = input.read()
            if (firstByte < 0) return null
            header[0] = firstByte.toByte()
            input.readFully(header, 1, HEADER_SIZE - 1)
            val buffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            val command = buffer.getInt()
            val arg0 = buffer.getInt()
            val arg1 = buffer.getInt()
            val length = buffer.getInt()
            val sum = buffer.getInt()
            val magic = buffer.getInt()
            if (magic != command.inv()) badPacket("bad adb packet magic for ${commandName(command)}")
            if (length < 0 || length > maxData) badPacket("adb packet too large: $length")
            val data = if (length == 0) EMPTY else ByteArray(length).also { input.readFully(it) }
            if (verifyChecksum && checksum(data) != sum) badPacket("bad adb packet checksum")
            return AdbMessage(command, arg0, arg1, data)
        }
    }
}
