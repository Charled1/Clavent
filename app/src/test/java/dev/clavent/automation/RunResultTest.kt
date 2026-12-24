package dev.clavent.automation

import org.junit.Test

class RunResultTest {
    @Test fun background_prompt_starts_with_preamble() =
        org.junit.Assert.assertTrue(backgroundPrompt("x").startsWith(dev.clavent.chat.ChatHistory.BACKGROUND_PREAMBLE + "\nx"))
}
