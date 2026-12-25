package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.ui.theme.Space

/** Yazılı sabah/akşam özeti: master switch, per-slot switches and their times (no typed times, like quiet hours). */
@Composable
internal fun WrittenDigestBlock(app: ClaventApp) {
    val enabled by app.settings.digest.enabled.collectAsState()
    val morningOn by app.settings.digest.morningOn.collectAsState()
    val eveningOn by app.settings.digest.eveningOn.collectAsState()
    val morningTime by app.settings.digest.morningTime.collectAsState()
    val eveningTime by app.settings.digest.eveningTime.collectAsState()
    var picking by remember { mutableStateOf<Boolean?>(null) }
    PlainSwitch(
        stringResource(R.string.digest_settings_title),
        stringResource(R.string.digest_settings_desc),
        enabled,
        last = !enabled,
    ) { app.settings.digest.setEnabled(it) }
    if (enabled) {
        Column(Modifier.padding(start = Space.lg)) {
            PlainSwitch(stringResource(R.string.digest_morning), null, morningOn) { app.settings.digest.setMorningOn(it) }
            if (morningOn) PlainLine(stringResource(R.string.digest_morning_time), action = morningTime) { picking = true }
            PlainSwitch(stringResource(R.string.digest_evening), null, eveningOn, last = !eveningOn) { app.settings.digest.setEveningOn(it) }
            if (eveningOn) PlainLine(stringResource(R.string.digest_evening_time), action = eveningTime, last = true) { picking = false }
        }
    }
    picking?.let { morning ->
        StitchTimeDialog(
            if (morning) morningTime else eveningTime,
            if (morning) "08:00" else "21:00",
            onDismiss = { picking = null },
        ) { picked ->
            if (morning) {
                app.settings.digest.setMorningTime(picked)
            } else {
                app.settings.digest.setEveningTime(picked)
            }
            picking = null
        }
    }
}
