package dev.clavent.assistant

import android.R
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import dev.clavent.ClaventApp
import dev.clavent.ui.theme.ClaventTheme
import kotlinx.coroutines.flow.update

/** ADR-0053 (B): the sheet the power button opens, over the app in front or the lock screen. */
class AssistSheetActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        val app = application as ClaventApp
        if (savedInstanceState == null) talkFor(app, intent)
        // Translucent windows ignore adjustResize; the sheet keeps above the keyboard with Compose insets.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContent {
            val theme by app.settings.theme.collectAsState()
            ClaventTheme(theme) {
                AssistSheet(
                    app,
                    locked = AssistContext.Holder.locked,
                    onFull = {
                        // Round 2: the sheet grows into the full-screen voice mode, in the same conversation.
                        startActivity(Intent(this, VoiceModeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        @Suppress("DEPRECATION")
                        overridePendingTransition(R.anim.fade_in, R.anim.fade_out)
                        finish()
                    },
                    onClose = { finish() },
                )
            }
        }
    }

// ADR-0055: the wake word pauses while this is on screen.
    override fun onStart() {
        super.onStart()
        (application as ClaventApp).voiceSurfaces.update { it + 1 }
    }

    override fun onStop() {
        (application as ClaventApp).voiceSurfaces.update { (it - 1).coerceAtLeast(0) }
        super.onStop()
    }

    /** singleTask: a second press arrives here; on the lock screen it is a fresh short conversation too (device check 2.8). */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val app = application as ClaventApp
        if (!intent.getBooleanExtra(EXTRA_OWNER, false)) {
            talkFor(app, intent)
            // The lock state and the screen line belong to this press; the sheet is built again for it.
            recreate()
        }
    }

    /** The one chat; on a locked phone a chat of its own, so nobody who picks it up can ask about what was said before. */
    private fun talkFor(
        app: ClaventApp,
        intent: Intent,
    ) {
        if (intent.getBooleanExtra(EXTRA_OWNER, false)) return
        if (AssistContext.Holder.locked) app.chat.newChat() else app.chat.openMain()
    }

    companion object {
        /** Reopened by the owner gate (ADR-0053): keep the conversation that is waiting. */
        const val EXTRA_OWNER = "owner"
    }
}
