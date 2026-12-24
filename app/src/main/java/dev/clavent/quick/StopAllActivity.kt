package dev.clavent.quick

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.ui.theme.ClaventTheme

/**
 * Tasarım 5 güven: "Hepsini durdur" from the working notification or the bubble asks first. Durdur stops every chat,
 * task and held call ([ClaventApp.stopEverything]); "Devam etsin" or closing changes nothing. Not exported.
 */
class StopAllActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as ClaventApp
        setContent {
            val theme by app.settings.theme.collectAsState()
            ClaventTheme(theme) {
                AlertDialog(
                    onDismissRequest = ::finish,
                    title = { Text(stringResource(R.string.stop_all_title)) },
                    text = { Text(stringResource(R.string.stop_all_body)) },
                    confirmButton = {
                        TextButton(onClick = {
                            app.stopEverything()
                            finish()
                        }) { Text(stringResource(R.string.stop_all_confirm)) }
                    },
                    dismissButton = { TextButton(onClick = ::finish) { Text(stringResource(R.string.stop_all_keep)) } },
                )
            }
        }
    }

    companion object {
        fun intent(context: android.content.Context) =
            android.content.Intent(context, StopAllActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
}
