package dev.clavent.assistant

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.speech.RecognitionService

/** ADR-0053: a real speech recognizer to forward to; Google first, never Clavent's own. */
object RecognizerPick {
    fun pick(
        candidates: List<String>,
        self: String,
    ): String? {
        val others = candidates.filter { it != self }
        return others.firstOrNull { it.startsWith("com.google.") } ?: others.firstOrNull()
    }

    /** Clavent's own microphone skips the hop when its forwarding recognizer became the phone's default. */
    fun bypass(context: Context): ComponentName? {
        val self = ComponentName(context, ClaventRecognitionService::class.java).flattenToString()
        val default = runCatching { Settings.Secure.getString(context.contentResolver, "voice_recognition_service") }.getOrNull()
        return if (default == self) component(context) else null
    }

    fun component(context: Context): ComponentName? {
        val self = ComponentName(context, ClaventRecognitionService::class.java).flattenToString()
        val all =
            runCatching {
                context.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
                    .map { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name).flattenToString() }
            }.getOrDefault(emptyList())
        return pick(all, self)?.let(ComponentName::unflattenFromString)
    }
}
