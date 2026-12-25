package dev.clavent.automation

import dev.clavent.chat.ChatHistory
import org.junit.Test

class RunResultTest {
    @Test fun background_prompt_starts_with_preamble() = org.junit.Assert.assertTrue(backgroundPrompt("x").startsWith(ChatHistory.BACKGROUND_PREAMBLE + "\nx"))
}
