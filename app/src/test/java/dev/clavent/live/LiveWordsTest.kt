package dev.clavent.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveWordsTest {
    @Test fun `short orders are understood with capitals and full stops`() {
        assertEquals(LiveWord.STOP, LiveWords.of("Dur.", taken = false))
        assertEquals(LiveWord.TAKE, LiveWords.of("Devral!", taken = false))
        assertEquals(LiveWord.GIVE, LiveWords.of("Geri ver", taken = true))
        assertEquals(LiveWord.SHOW, LiveWords.of("Öne  al", taken = false))
    }

    @Test fun `go on gives the phone back only while the user has it`() {
        assertEquals(LiveWord.GIVE, LiveWords.of("devam et", taken = true))
        assertNull(LiveWords.of("devam et", taken = false))
    }

    @Test fun `an order inside a sentence is a request`() {
        assertNull(LiveWords.of("Bana göster hangi restoran açık", taken = false))
        assertNull(LiveWords.of("Müziği durdur", taken = false))
    }
}
