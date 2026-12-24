package dev.clavent.budget

/** Where a budget record came from; the screen shows a small badge for receipt, chat and recurring records. */
enum class EntrySource { MANUAL, CHAT, RECEIPT, IMPORT, RECURRING, BANK }
