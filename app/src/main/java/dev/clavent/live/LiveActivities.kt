package dev.clavent.live

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.lifecycleScope
import dev.clavent.ClaventApp
import dev.clavent.MainActivity
import dev.clavent.R
import dev.clavent.budget.ui.MoneyPage
import dev.clavent.ui.futures.ConfirmGate
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.page
import kotlinx.coroutines.launch

/** What the last live talk did. */
class LiveSummaryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val summary = LiveDesk.last
        if (summary == null) {
            finish()
            return
        }
        val app = application as ClaventApp
        setContent {
            val theme by app.settings.theme.collectAsState()
            ClaventTheme(theme) {
                Box(Modifier.fillMaxSize().page().systemBarsPadding()) {
                    MoneyPage(stringResource(R.string.live_summary_title), ::finish) { LiveSummaryView(summary, ::openChat) }
                }
            }
        }
    }

    private fun openChat() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_TAB, Destination.CHAT.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
    }
}

/** Only the fingerprint sheet, over the app Clavent works in, for a card of the live strip that needs it. */
class LiveFingerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as ClaventApp
        val card = app.approvals.pending.value.firstOrNull { it.id == intent.getIntExtra(EXTRA_CARD, -1) }
        if (card == null) {
            finish()
            return
        }
        lifecycleScope.launch {
            if (ConfirmGate.confirm(this@LiveFingerActivity, getString(R.string.approval_fingerprint_title), card.title)) {
                app.approvals.resolve(card.id, true, verified = true)
            }
            finish()
        }
    }

    companion object {
        private const val EXTRA_CARD = "card"

        fun intent(
            context: Context,
            card: Int,
        ): Intent = Intent(context, LiveFingerActivity::class.java).putExtra(EXTRA_CARD, card).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
