package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.engine.EngineCrashGuard
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * P0-08: what can be done about an engine that keeps stopping (Diagnostics and Model): [repair] and, once the guard has
 * given up, one more try. Model also shows the stops themselves ([told] false); Diagnostics has said them already.
 * Draws nothing when nothing stopped inside the guard window and [told] is false.
 */
@Composable
fun engineCrashLoopPanel(
    app: ClaventApp,
    told: Boolean = false,
    repair: @Composable () -> Unit = {},
    onChanged: () -> Unit = {},
) {
    val crashGuard = app.dshEngine.crashGuard
    val recent = crashGuard.recentCrashes()
    if (recent.isEmpty() && !told) return
    var working by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Column {
        if (!told) EngineStops(crashTimes(recent))
        Row(horizontalArrangement = Arrangement.spacedBy(Space.xl)) {
            repair()
            if (crashGuard.isTripped()) {
                DiagGo(stringResource(R.string.engine_crash_loop_retry), enabled = !working) {
                    working = true
                    scope.launch {
                        crashGuard.allowOneRetry()
                        // One shot only: a crash here is recorded and blocks again until the next tap.
                        runCatching { app.dshEngine.client() }
                        working = false
                        onChanged()
                    }
                }
            }
        }
    }
}

/** The stops of the last minutes as quiet lines under the model's own state. */
@Composable
internal fun EngineStops(stops: List<Pair<String, String>>) {
    Column(Modifier.padding(top = Space.sm)) {
        Text(stringResource(R.string.engine_crash_loop_title), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.warn)
        stops.forEach { (time, reason) ->
            Text(stringResource(R.string.engine_crash_loop_line, time, reason), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
        }
    }
}

/** The newest stops, each with its time and short reason. */
internal fun crashTimes(recent: List<EngineCrashGuard.Crash>): List<Pair<String, String>> {
    val time = SimpleDateFormat(TIME_PATTERN, Locale.US)
    return recent.takeLast(CRASHES_SHOWN).map { time.format(Date(it.atMs)) to it.reason }
}

private const val TIME_PATTERN = "HH:mm:ss"
private const val CRASHES_SHOWN = 5
