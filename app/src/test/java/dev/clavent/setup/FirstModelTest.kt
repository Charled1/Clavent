package dev.clavent.setup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FirstModelTest {
    @Test fun `the service is one the engine can use`() {
        assertTrue(FirstModel.spec().isValid())
        assertTrue(FirstModel.spec(emptyList()).isValid())
        assertTrue(FirstModel.KEY_PAGE.startsWith("https://aistudio.google.com/"))
    }

    @Test fun `free models are tried first and only those that talk`() {
        val listed = listOf("models/gemini-4-carbon", "models/gemini-9-flash", "models/gemini-3.6-flash", "models/gemini-3.8-flash-tts", "models/gemini-embedding-2", "models/gemini-3.8-flash")
        assertEquals(listOf("gemini-3.8-flash", "gemini-3.6-flash", "gemini-9-flash"), FirstModel.toTry(listed))
        assertEquals(listOf("gemini-4-carbon", "gemini-9-flash", "gemini-3.6-flash", "gemini-3.8-flash"), FirstModel.talkers(listed))
        assertEquals(emptyList<String>(), FirstModel.toTry(listOf("text-bison")))
        assertEquals(FirstModel.TRIES, FirstModel.toTry((1..9).map { "gemini-$it-flash" }).size)
    }

    @Test fun `a busy free model is stood in for by its sisters, never by another company`() {
        val known = listOf("models/gemini-3.8-flash", "gemini-3.6-flash", "gemini-9-pro", "gemini-flash-latest")
        assertEquals(listOf("gemini-3.6-flash", "gemini-flash-latest"), FirstModel.standIns(FirstModel.ID, "gemini-3.8-flash", known))
        assertEquals(emptyList<String>(), FirstModel.standIns("anthropic", "m", known))
        assertEquals(emptyList<String>(), FirstModel.standIns(FirstModel.ID, "gemini-3.8-flash", emptyList()))
    }

    @Test fun `a key is told from a sentence or an address`() {
        val key = "Zx9".repeat(13)
        assertEquals(key, FirstModel.keyIn("  $key\n"))
        assertNull(FirstModel.keyIn(null))
        assertNull(FirstModel.keyIn("kısa"))
        assertNull(FirstModel.keyIn("bu bir anahtar değil, sıradan bir cümle"))
        assertNull(FirstModel.keyIn("https://aistudio.google.com/apikey"))
    }
}
