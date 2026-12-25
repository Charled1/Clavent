package dev.clavent.automation

import dev.clavent.chat.ChatHistory

// RunResult lives in :mcp (dev.clavent.automation package, G2/A1); same package, no import needed.

/** A background run's prompt: marked so [ChatHistory] keeps it out of the chat list. */
fun backgroundPrompt(prompt: String): String = ChatHistory.BACKGROUND_PREAMBLE + "\n" + prompt
