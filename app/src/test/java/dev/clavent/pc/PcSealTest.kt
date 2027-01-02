package dev.clavent.pc

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The phone's side of the seal. The numbers are the ones of `pc/guests/phone_tests.blood`, so the two stay one line. */
class PcSealTest {
    private val secret = "00112233445566778899aabbccddeeff".repeat(2)
    private val words = "{\"do\":\"bak ığüşöç\"}"
    private val sealed = "000102030405060708090a0bbb89f4f7aaf1c4ba1b80c83792a6debd6e5f98744a301a383a9cb4840951799d0a8f538dc06542b6d8"

    @Test
    fun `the computer's own numbers come out`() {
        val key = PcSeal.key(secret, "a1b2")
        assertEquals("d931536907595d0380491396881988a7752e9626483b4220908802ee7e5264e2", key)
        assertEquals(sealed, PcSeal.seal(key, ByteArray(12) { it.toByte() }, PcSeal.up("a1b2"), words).hex())
        assertEquals(words, PcSeal.unseal(key, PcSeal.up("a1b2"), requireNotNull(sealed.unhex())))
    }

    @Test
    fun `another key, purpose or a bent byte opens nothing`() {
        val key = PcSeal.key(secret, "a1b2")
        val body = requireNotNull(sealed.unhex())
        assertNull(PcSeal.unseal(key, PcSeal.up("a1b3"), body))
        assertNull(PcSeal.unseal(PcSeal.key(secret, "a1b3"), PcSeal.up("a1b2"), body))
        assertNull(PcSeal.unseal(key, PcSeal.up("a1b2"), body.copyOf().also { it[20] = (it[20] + 1).toByte() }))
        assertNull(PcSeal.unseal(key, PcSeal.up("a1b2"), body.copyOf(20)))
    }

    @Test
    fun `a frame is read back only for its own phone`() {
        val raw = PcSeal.frame("a1", byteArrayOf(7, 8)).drop(4).toByteArray()
        assertArrayEquals(byteArrayOf(7, 8), PcSeal.body("a1", raw))
        assertNull(PcSeal.body("b2", raw))
        assertNull(PcSeal.body("a1", byteArrayOf(1)))
    }

    @Test
    fun `only a link to a computer nearby is taken`() {
        val link = PcLink.parse("clavent://pc?k=$secret&p=8791&a=100.70.1.2,8.8.8.8,192.168.1.5,evil.example&n=Ev%20PC")
        assertEquals(PcLink(secret, listOf("100.70.1.2", "192.168.1.5"), 8791, "Ev PC"), link)
        listOf(
            null,
            "",
            "clavent://open/pc?k=$secret&p=1&a=10.0.0.1",
            "https://pc?k=$secret&p=1&a=10.0.0.1",
            "clavent://pc?k=00&p=1&a=10.0.0.1",
            "clavent://pc?k=$secret&p=70000&a=10.0.0.1",
            "clavent://pc?k=$secret&p=1&a=8.8.8.8",
        ).forEach { assertNull(it, PcLink.parse(it)) }
        assertEquals("PcLink(Ev PC)", link.toString())
    }
}
