package dev.clavent.assistant

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import dev.clavent.ClaventApp
import dev.clavent.live.LiveDesk
import dev.clavent.ui.theme.ClaventTheme
import kotlinx.coroutines.flow.update

/** Spec 2026-12-06: the full-screen, voice-only Clavent; opened from the sheet's ⤢ and the map's centre. It continues the open chat. */
class VoiceModeActivity : ComponentActivity() {
    private lateinit var surface: ComposeView
    private var autoListen = false

    companion object {
        private const val PREVIEW = "dev.clavent.LIVE_PREVIEW"

        fun live(context: Context): Intent =
            Intent(context, VoiceModeActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(PREVIEW, true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The live talk already listens; two ears on one microphone would cut each other off.
        if (LiveDesk.live) finish()
        (application as ClaventApp).chat.leaveHome()
        autoListen = savedInstanceState == null && !intent.getBooleanExtra(PREVIEW, false)
        setShowWhenLocked(!intent.getBooleanExtra(PREVIEW, false))
        surface = ComposeView(this)
        setContentView(surface)
    }

    override fun onStart() {
        super.onStart()
        val app = application as ClaventApp
        app.voiceSurfaces.update { it + 1 }
        surface.setContent {
            val theme by app.settings.theme.collectAsState()
            ClaventTheme(theme) {
                VoiceModeScreen(app, onClose = { finish() }, autoListen = autoListen)
            }
        }
    }

    override fun onStop() {
        // Dispose immediately even if Compose frames are suspended in the background.
        surface.disposeComposition()
        autoListen = false
        (application as ClaventApp).voiceSurfaces.update { (it - 1).coerceAtLeast(0) }
        super.onStop()
    }
}
