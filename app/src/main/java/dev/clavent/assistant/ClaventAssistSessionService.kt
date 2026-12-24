package dev.clavent.assistant

import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService

/** ADR-0053: one session per power-button / corner-swipe press. */
class ClaventAssistSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = ClaventAssistSession(this)
}
