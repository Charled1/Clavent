package dev.clavent.selfadb

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException

class AdbMessageTest {
    @Test fun `encode writes a 24 byte little-endian header then the data`() {
        val out = AdbMessage(AdbMessage.OPEN, 7, 0, "shell:".toByteArray(Charsets.US_ASCII)).encode()
        assertEquals(AdbMessage.HEADER_SIZE + 6, out.size)
        // command "OPEN" as big-endian integer of the ASCII name, stored little-endian: 'O','P','E','N'
        val openBytes = byteArrayOf('O'.code.toByte(), 'P'.code.toByte(), 'E'.code.toByte(), 'N'.code.toByte())
        assertArrayEquals(openBytes, out.copyOfRange(0, 4))
        assertArrayEquals(byteArrayOf(7, 0, 0, 0), out.copyOfRange(4, 8))
        // data length (6) little-endian at offset 12
        assertArrayEquals(byteArrayOf(6, 0, 0, 0), out.copyOfRange(12, 16))
        // checksum of "shell:" = 115+104+101+108+108+58 = 594, little-endian at offset 16
        assertArrayEquals(byteArrayOf(0x52, 0x02, 0, 0), out.copyOfRange(16, 20))
        // magic = bitwise NOT of command at offset 20
        val inverted = out.copyOfRange(0, 4).map { it.toInt().inv().toByte() }.toByteArray()
        assertArrayEquals(inverted, out.copyOfRange(20, 24))
    }

    @Test fun `checksum sums unsigned bytes`() {
        assertEquals(594, AdbMessage.checksum("shell:".toByteArray(Charsets.US_ASCII)))
        assertEquals(0, AdbMessage.checksum(ByteArray(0)))
        assertEquals(255, AdbMessage.checksum(byteArrayOf(0xff.toByte())))
    }

    @Test fun `encode then read round-trips and verifies the checksum when asked`() {
        val message = AdbMessage(AdbMessage.WRTE, 3, 9, "hello".toByteArray(Charsets.UTF_8))
        val read = AdbMessage.read(DataInputStream(ByteArrayInputStream(message.encode())), verifyChecksum = true)
        assertEquals(AdbMessage.WRTE, read?.command)
        assertEquals(3, read?.arg0)
        assertEquals(9, read?.arg1)
        assertArrayEquals("hello".toByteArray(Charsets.UTF_8), read?.data)
    }

    @Test fun `read returns null at a clean end of stream`() {
        assertNull(AdbMessage.read(DataInputStream(ByteArrayInputStream(ByteArray(0)))))
    }

    @Test fun `read rejects a bad magic`() {
        val bytes = AdbMessage(AdbMessage.CNXN, 1, 2, ByteArray(0)).encode()
        bytes[20] = (bytes[20].toInt() xor 0xff).toByte()
        assertThrows(IOException::class.java) {
            AdbMessage.read(DataInputStream(ByteArrayInputStream(bytes)))
        }
    }

    @Test fun `read rejects an oversized payload`() {
        val stream = ByteArrayOutputStream()
        val huge = AdbMessage(AdbMessage.WRTE, 1, 1, ByteArray(64))
        stream.write(huge.encode())
        assertThrows(IOException::class.java) {
            AdbMessage.read(DataInputStream(ByteArrayInputStream(stream.toByteArray())), maxData = 8)
        }
    }

    @Test fun `command names render for the known four letter commands`() {
        assertEquals("CNXN", AdbMessage.commandName(AdbMessage.CNXN))
        assertEquals("STLS", AdbMessage.commandName(AdbMessage.STLS))
    }
}
