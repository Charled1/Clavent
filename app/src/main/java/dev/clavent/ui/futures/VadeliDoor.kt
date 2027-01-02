package dev.clavent.ui.futures

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.engine.CrewStore
import dev.clavent.engine.StartArea
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Vadeli comes shut for everybody. Who already has keys here opened it before this door was built. */
internal fun futuresShut(
    opened: Boolean,
    hasKeys: Boolean,
) = !opened && !hasKeys

/** [content] once Vadeli is open; until then, in [frame], the one warning and the button that opens it. */
@Composable
internal fun VadeliGate(
    app: ClaventApp,
    frame: @Composable (@Composable () -> Unit) -> Unit = { it() },
    content: @Composable () -> Unit,
) {
    val opened by app.settings.futuresOpen.collectAsState()
    val hasKeys = remember { app.futuresSettings.hasCredentials() }
    val scope = rememberCoroutineScope()
    if (!futuresShut(opened, hasKeys)) return content()
    frame {
        VadeliDoor {
            scope.launch(Dispatchers.IO) { CrewStore(app.filesDir).join(StartArea.FUTURES) }
            app.settings.setFuturesOpen(true)
        }
    }
}

@Composable
internal fun VadeliDoor(onOpen: () -> Unit) =
    Column(Modifier.fillMaxWidth().padding(vertical = Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
        Text(stringResource(R.string.fut_door_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall, color = Cp.colors.labelPrimary)
        Text(stringResource(R.string.fut_door_loss), style = MaterialTheme.typography.bodyLarge, color = Cp.colors.warn)
        Text(stringResource(R.string.fut_door_how), style = MaterialTheme.typography.bodyLarge, color = Cp.colors.labelSecondary)
        CpButton(stringResource(R.string.fut_door_open), onOpen, Modifier.fillMaxWidth())
    }
