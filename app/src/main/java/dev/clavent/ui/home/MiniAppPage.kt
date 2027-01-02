package dev.clavent.ui.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.clavent.R
import dev.clavent.brain.MiniAnswer
import dev.clavent.brain.MiniEvent
import dev.clavent.brain.MiniPart
import dev.clavent.game.GameFiles
import dev.clavent.game.MiniGameActivity
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A light mini app on its own page: no browser, only what the engine put there, in Clavent's own shapes. */
@Composable
internal fun MiniAppPage(
    play: MiniAppPlay,
    modifier: Modifier,
    onError: () -> Unit,
    onClose: () -> Unit,
) {
    val blocked = stringResource(R.string.mini_blocked)
    val scope = rememberCoroutineScope()
    val owner = LocalLifecycleOwner.current
    var page by remember(play) { mutableStateOf<MiniAnswer.Page?>(null) }

    suspend fun send(event: MiniEvent) {
        when (val answer = play.send(event, blocked)) {
            is MiniAnswer.Page -> page = answer
            is MiniAnswer.Broken -> onError()
        }
    }
    LaunchedEffect(play) { send(MiniEvent.Open) }
    if (page?.game == true) {
        MiniGame(play, onError, onClose)
        return
    }
    val ticks = page?.ticks == true
    LaunchedEffect(play, ticks) {
        // Only while the page is on the screen: a mini app never works on its own.
        if (ticks) {
            owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    delay(SECOND)
                    send(MiniEvent.Tick)
                }
            }
        }
    }
    MiniAppParts(page?.parts.orEmpty(), modifier) { at, label, typed -> scope.launch { send(MiniEvent.Touch(at, label, typed)) } }
}

/** A game has a page of its own; when it closes, the shelf is there again. */
@Composable
private fun MiniGame(
    play: MiniAppPlay,
    onError: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var opened by rememberSaveable { mutableStateOf(false) }
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            scope.launch { if (play.gameOver(GameFiles(context.filesDir, play.id))) onClose() else onError() }
        }
    LaunchedEffect(play) {
        if (!opened) {
            opened = true
            play.gameReady(GameFiles(context.filesDir, play.id))
            launcher.launch(MiniGameActivity.intent(context, play.id))
        }
    }
}

@Composable
internal fun MiniAppParts(
    parts: List<MiniPart>,
    modifier: Modifier,
    onTouch: (Int, String, String) -> Unit,
) {
    val c = Cp.colors
    val type = MaterialTheme.typography
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(horizontal = Space.page, vertical = Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        parts.forEachIndexed { i, part ->
            when (part) {
                is MiniPart.Title -> Text(part.text, Modifier.semantics { heading() }, style = type.titleLarge, color = c.labelPrimary)
                is MiniPart.Text -> Text(part.text, style = type.bodyLarge, color = c.labelSecondary)
                is MiniPart.Big -> Text(part.text, style = type.displaySmall, color = c.labelPrimary)
                is MiniPart.Bar -> MiniBar(part)
                is MiniPart.Button -> CpButton(part.text, { onTouch(i, part.text, "") }, Modifier.fillMaxWidth(), primary = parts.indexOfFirst { it is MiniPart.Button } == i)
                is MiniPart.Check -> MiniCheck(part) { onTouch(i, part.text, "") }
                is MiniPart.Field -> MiniField(part) { onTouch(i, part.text, it) }
                MiniPart.Draw -> Unit
            }
        }
    }
}

@Composable
private fun MiniBar(part: MiniPart.Bar) {
    val share = if (part.of > 0) (part.value / part.of).toFloat().coerceIn(0f, 1f) else 0f
    Box(
        Modifier.fillMaxWidth().height(BAR).clip(CircleShape).background(Cp.colors.bgLayer2)
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(share, 0f..1f) },
    ) {
        Box(Modifier.fillMaxWidth(share).fillMaxHeight().background(Cp.colors.accent, CircleShape))
    }
}

@Composable
private fun MiniCheck(
    part: MiniPart.Check,
    onTouch: () -> Unit,
) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = TOUCH).clip(Radius.lg).toggleable(part.on, role = Role.Checkbox) { onTouch() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        Checkbox(part.on, null, colors = CheckboxDefaults.colors(checkedColor = c.accent, checkmarkColor = c.bgBase, uncheckedColor = c.labelSecondary))
        Text(part.text, style = MaterialTheme.typography.bodyLarge, color = if (part.on) c.labelSecondary else c.labelPrimary)
    }
}

/** What is typed goes to the app when the user confirms it, so half a word never counts. */
@Composable
private fun MiniField(
    part: MiniPart.Field,
    onDone: (String) -> Unit,
) {
    var typed by remember(part) { mutableStateOf(part.value) }
    val done = {
        onDone(typed)
        typed = part.value
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        OutlinedTextField(
            typed,
            { typed = it.take(MAX_TYPED) },
            Modifier.weight(1f),
            label = { Text(part.text) },
            singleLine = true,
            shape = Radius.lg,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { done() }),
        )
        CpButton(stringResource(R.string.mini_field_ok), done, enabled = typed != part.value, primary = false)
    }
}

private const val SECOND = 1_000L
private const val MAX_TYPED = 2_000
private val BAR = 12.dp
private val TOUCH = 48.dp
