package dev.clavent.assistant

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.voice.VoiceInteractionSession
import dev.clavent.ClaventApp

/**
 * ADR-0053: opens Clavent's sheet over the app in front (and over the lock screen). The assist data names the app and
 * its window; the screen's text is never copied here (screen_read reads it when Clavent needs it).
 */
class ClaventAssistSession(context: Context) : VoiceInteractionSession(context) {
    private val main = Handler(Looper.getMainLooper())

    override fun onShow(
        args: Bundle?,
        showFlags: Int,
    ) {
        super.onShow(args, showFlags)
        val locked = context.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        AssistContext.Holder.start(locked)
        val ownerGate = (context.applicationContext as ClaventApp).ownerGate
        if (locked) ownerGate.arm() else ownerGate.disarm()
        startAssistantActivity(
            Intent(context, AssistSheetActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        )
        // The assist data may come after onShow; the session window itself shows nothing, so it goes once that is in.
        main.postDelayed({ hide() }, HIDE_MS)
    }

    override fun onHandleAssist(state: AssistState) {
        val structure = state.assistStructure ?: return
        if (AssistContext.Holder.locked) return
        val pkg = structure.activityComponent?.packageName
        val label =
            pkg?.let { p ->
                runCatching { context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(p, 0)).toString() }.getOrNull()
            }
        val title = if (structure.windowNodeCount > 0) structure.getWindowNodeAt(0).title?.toString() else null
        AssistContext.Holder.set(AssistContext.from(label, title), pkg)
    }

    override fun onHide() {
        main.removeCallbacksAndMessages(null)
        super.onHide()
    }

    private companion object {
        const val HIDE_MS = 1500L
    }
}
