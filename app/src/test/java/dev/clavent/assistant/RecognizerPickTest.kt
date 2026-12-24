package dev.clavent.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** ADR-0053: choosing Clavent as assistant can make its recognizer the default; it forwards to a real one, never itself. */
class RecognizerPickTest {
    private val self = "dev.clavent/dev.clavent.assistant.ClaventRecognitionService"
    private val google = "com.google.android.googlequicksearchbox/com.google.android.voicesearch.serviceapi.GoogleRecognitionService"
    private val xiaomi = "com.xiaomi.mibrain.speech/com.xiaomi.mibrain.speech.asr.AsrService"

    @Test fun `never picks Orion itself`() {
        assertNull(RecognizerPick.pick(listOf(self), self))
        assertEquals(xiaomi, RecognizerPick.pick(listOf(self, xiaomi), self))
    }

    @Test fun `prefers Google when it is there`() {
        assertEquals(google, RecognizerPick.pick(listOf(xiaomi, self, google), self))
    }

    @Test fun `nothing installed means no recognizer`() {
        assertNull(RecognizerPick.pick(emptyList(), self))
    }
}
