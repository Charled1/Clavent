package dev.clavent.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.EOFException

class ImapReaderTest {
    private fun reader(
        text: String,
        most: Long = 10_000,
    ) = ImapReader(text.byteInputStream(), most)

    @Test
    fun `status lines keep their text, data lines their values`() {
        val r = reader("* OK [UIDVALIDITY 5] (açık\r\n* 3 FETCH (UID 4 BODY[1.2]<0> {5}\r\na)\"b\n FLAGS (\\Seen) X NIL Y \"a\\\"b\")\r\na1 NO [X] olmaz\r\n")
        assertEquals("[UIDVALIDITY 5] (açık", r.reply().rest)
        val fetch = r.reply().items.single().group()
        assertEquals(listOf("UID", "4", "BODY[1.2]<0>", "a)\"b\n", "FLAGS", null, "X", null, "Y", "a\"b"), fetch.map { it.text() })
        assertEquals("NO", r.reply().kind)
    }

    @Test
    fun `a server cannot fill the memory, nest without end or stop in the middle unseen`() {
        assertEquals(MailTrouble.TOO_BIG, assertThrows(MailException::class.java) { reader("* 1 FETCH ({999999999}\r\n").reply() }.why)
        assertEquals(MailTrouble.TOO_BIG, assertThrows(MailException::class.java) { reader("* OK " + "x".repeat(500), 100).reply() }.why)
        assertEquals(MailTrouble.SERVER, assertThrows(MailException::class.java) { reader("* X " + "(".repeat(500)).reply() }.why)
        assertEquals(MailTrouble.SERVER, assertThrows(MailException::class.java) { reader("* X ({x}\r\n").reply() }.why)
        assertThrows(EOFException::class.java) { reader("* 1 FETCH ({50}\r\nabc").reply() }
    }
}
