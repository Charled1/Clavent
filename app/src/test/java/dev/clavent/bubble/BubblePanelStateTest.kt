package dev.clavent.bubble

import dev.clavent.chat.StepState
import org.junit.Assert.assertEquals
import org.junit.Test

/** The pill's one sentence, from the rows and the header the panel shows. */
class BubblePanelStateTest {
    @Test fun `the pill says the step under way, whole`() {
        val rows = listOf(BubbleStepUi("Ekran okundu", StepState.DONE), BubbleStepUi("Bağlı servis kullanılıyor", StepState.ACTIVE))
        assertEquals("Bağlı servis kullanılıyor", bubblePillLabel(rows, "Görev çalışıyor"))
    }

    @Test fun `a finished step is never shown as the one under way`() {
        assertEquals("Görev çalışıyor", bubblePillLabel(listOf(BubbleStepUi("Ekran okundu", StepState.DONE)), "Görev çalışıyor"))
        assertEquals("2 görev çalışıyor", bubblePillLabel(emptyList(), "2 görev çalışıyor"))
    }
}
