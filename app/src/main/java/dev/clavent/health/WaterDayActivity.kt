package dev.clavent.health

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import dev.clavent.ClaventApp
import dev.clavent.diag.DiagLog
import dev.clavent.health.ui.WaterDaySheet
import dev.clavent.ui.theme.ClaventTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The evening question's sheet over whatever is on screen (ADR-0099). Closing it answers nothing. Not exported. */
class WaterDayActivity : ComponentActivity() {
    private var ask by mutableStateOf<WaterAsk.Day?>(null)

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as ClaventApp
        val due = intent.getLongExtra(EXTRA_DUE, -1)
        lifecycleScope.launch {
            // A day that is over or answered from the notification has nothing left to ask.
            ask = withContext(Dispatchers.IO) { runCatching { app.healthDesk.water.desk.day(due) }.getOrNull() } ?: return@launch finish()
        }
        setContent {
            val theme by app.settings.theme.collectAsState()
            val day = ask ?: return@setContent
            ClaventTheme(theme) {
                ModalBottomSheet(onDismissRequest = ::finish, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
                    WaterDaySheet(day) { glasses -> answer(app, due, glasses) }
                }
            }
        }
    }

    private fun answer(
        app: ClaventApp,
        due: Long,
        glasses: Int?,
    ) {
        app.scope.launch(Dispatchers.IO) {
            try {
                app.healthDesk.water.desk.closeDay(due, glasses)
            } catch (e: Exception) {
                DiagLog.error("water", "evening answer failed", e)
            }
            app.healthDesk.water.refresh()
        }
        finish()
    }

    companion object {
        private const val EXTRA_DUE = "dueAt"

        fun intent(
            context: Context,
            dueAt: Long,
        ): Intent =
            Intent(context, WaterDayActivity::class.java)
                .putExtra(EXTRA_DUE, dueAt)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }
}
