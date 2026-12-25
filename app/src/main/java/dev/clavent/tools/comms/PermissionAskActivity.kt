package dev.clavent.tools.comms

import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Space

/**
 * Hosts the permission ask for [PermissionGate]; not exported. Shows Clavent's own reason first; "İzin ver" opens Android's
 * dialog, "Şimdi değil" (or closing the sheet) records the decline for today. Android's own "deny" counts the same.
 */
class PermissionAskActivity : ComponentActivity() {
    private lateinit var perms: List<String>
    private var asked = false

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        perms = intent.getStringArrayExtra(EXTRA)?.filter { it in PermissionGate.ALLOWED }.orEmpty()
        if (perms.isEmpty()) {
            finish()
            return
        }
        asked = savedInstanceState?.getBoolean(KEY_ASKED) == true
        if (asked) return
        val reasons = perms.mapNotNull { PermissionGate.reasonRes(it) }.distinct()
        val app = application as ClaventApp
        setContent {
            val theme by app.settings.theme.collectAsState()
            ClaventTheme(theme) {
                ModalBottomSheet(
                    onDismissRequest = ::later,
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    containerColor = Cp.colors.bgModule,
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = Space.lg).padding(bottom = Space.lg).navigationBarsPadding(),
                        verticalArrangement = Arrangement.spacedBy(Space.sm),
                    ) {
                        Text(stringResource(R.string.perm_ask_title), style = MaterialTheme.typography.titleMedium, color = Cp.colors.labelPrimary)
                        reasons.forEach { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelPrimary) }
                        Text(stringResource(R.string.perm_ask_note), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
                        Row(Modifier.fillMaxWidth().padding(top = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.sm, Alignment.End)) {
                            TextButton(onClick = ::later) { Text(stringResource(R.string.perm_ask_later)) }
                            CpButton(stringResource(R.string.perm_ask_allow), onClick = ::allow)
                        }
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_ASKED, asked)
    }

    private fun later() {
        if (asked) return
        PermissionDeclines.of(this).decline(perms)
        finish()
    }

    private fun allow() {
        if (asked) return
        asked = true
        requestPermissions(perms.toTypedArray(), 1)
    }

    @Deprecated("Platform callback; the activity hosts a single raw request.")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val declines = PermissionDeclines.of(this)
        val denied = permissions.filterIndexed { i, _ -> grantResults.getOrNull(i) != PackageManager.PERMISSION_GRANTED }
        declines.clear(permissions.filter { it !in denied })
        if (denied.isNotEmpty()) declines.decline(denied)
        finish()
    }

    companion object {
        const val EXTRA = "permissions"
        private const val KEY_ASKED = "asked"
    }
}
