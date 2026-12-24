package dev.clavent.automation

// RunResult lives in :mcp (dev.clavent.automation package, G2/A1); same package, no import needed.

/** A background run's prompt: marked so [dev.clavent.chat.ChatHistory] keeps it out of the chat list. */
fun backgroundPrompt(prompt: String): String = dev.clavent.chat.ChatHistory.BACKGROUND_PREAMBLE + "\n" + prompt
