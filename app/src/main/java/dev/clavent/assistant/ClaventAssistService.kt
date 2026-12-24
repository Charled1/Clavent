package dev.clavent.assistant

import android.service.voice.VoiceInteractionService

/** ADR-0053: the system binds this when the user picks Clavent as the digital assistant. Sessions do the work. */
class ClaventAssistService : VoiceInteractionService()
