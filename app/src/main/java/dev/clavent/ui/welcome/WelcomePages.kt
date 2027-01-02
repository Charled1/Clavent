package dev.clavent.ui.welcome

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.ThinkingDots
import dev.clavent.ui.theme.WelcomeColors
import dev.clavent.ui.theme.panelFill
import dev.clavent.ui.theme.panelLine

/** A page never grows wider than a phone held in the hand: on a tablet it stands in the middle. */
internal val WELCOME_WIDTH = 480.dp

/** One question, what it needs, and the buttons at the bottom where the thumb is. */
@Composable
internal fun WelcomePage(
    title: String,
    body: String?,
    progress: Float,
    buttons: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val done by animateFloatAsState(progress, label = "way")
    val thread = Cp.colors.accent
    val track = Cp.colors.bgModule
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().height(4.dp).drawBehind {
                drawRect(track)
                drawRect(thread, size = Size(size.width * done, size.height))
            },
        )
        Column(Modifier.weight(1f).widthIn(max = WELCOME_WIDTH).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.xl).padding(top = Space.xxl)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = Cp.colors.labelPrimary)
            if (body != null) Text(body, Modifier.padding(top = Space.sm), style = MaterialTheme.typography.bodyLarge, color = Cp.colors.labelSecondary)
            Spacer(Modifier.height(Space.lg))
            content()
            Spacer(Modifier.height(Space.lg))
        }
        Column(
            Modifier.widthIn(max = WELCOME_WIDTH).fillMaxWidth().padding(horizontal = Space.xl).padding(bottom = Space.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Space.xs),
            content = buttons,
        )
    }
}

@Composable
internal fun WelcomeButton(
    text: String,
    enabled: Boolean = true,
    busy: Boolean = false,
    onClick: () -> Unit,
) = CpButton(text, onClick, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = enabled, busy = busy)

@Composable
internal fun WelcomeLink(
    text: String,
    onClick: () -> Unit,
) = TextButton(onClick, Modifier.heightIn(min = Space.touch)) { Text(text, style = MaterialTheme.typography.labelLarge, color = Cp.colors.accentText) }

@Composable
internal fun WayPage(
    usesPhone: Boolean,
    onPick: (Boolean) -> Unit,
    onNext: () -> Unit,
) = WelcomePage(
    stringResource(R.string.welcome_way_title),
    stringResource(R.string.welcome_way_body),
    WelcomeFlow.progress(WelcomeStage.WAY),
    buttons = { WelcomeButton(stringResource(R.string.welcome_next), onClick = onNext) },
) {
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(Space.md)) {
        Way(stringResource(R.string.welcome_talk_title), stringResource(R.string.welcome_talk_body), !usesPhone) { onPick(false) }
        Way(stringResource(R.string.welcome_phone_title), stringResource(R.string.welcome_phone_body), usesPhone) { onPick(true) }
    }
}

@Composable
private fun Way(
    title: String,
    body: String,
    picked: Boolean,
    onPick: () -> Unit,
) {
    val c = Cp.colors
    val ground = if (picked) Modifier.background(c.accentSoft).border(2.dp, c.accent, Radius.panel) else Modifier.panelFill().panelLine(Radius.panel)
    Column(
        Modifier.fillMaxWidth().clip(Radius.panel).then(ground).selectable(picked, role = Role.RadioButton, onClick = onPick).padding(Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = c.labelPrimary)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
    }
}

@Composable
internal fun ServicePage(
    onOpen: () -> Unit,
    onHaveKey: () -> Unit,
    onOther: () -> Unit,
    onLater: () -> Unit,
) = WelcomePage(
    stringResource(R.string.welcome_service_title),
    stringResource(R.string.welcome_service_body),
    WelcomeFlow.progress(WelcomeStage.SERVICE),
    buttons = {
        WelcomeButton(stringResource(R.string.welcome_service_open), onClick = onOpen)
        WelcomeLink(stringResource(R.string.welcome_service_have), onHaveKey)
        WelcomeLink(stringResource(R.string.welcome_service_other), onOther)
        WelcomeLink(stringResource(R.string.welcome_later), onLater)
    },
) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.lg)) {
        Step(1, stringResource(R.string.welcome_service_1))
        Step(2, stringResource(R.string.welcome_service_2)) { KeyPagePicture() }
        Step(3, stringResource(R.string.welcome_service_3))
        Text(stringResource(R.string.welcome_service_note), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
    }
}

@Composable
private fun Step(
    number: Int,
    text: String,
    picture: (@Composable () -> Unit)? = null,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        Box(Modifier.size(28.dp).background(Cp.colors.accentSoft, CircleShape), Alignment.Center) {
            Text(number.toString(), style = MaterialTheme.typography.labelLarge, color = Cp.colors.accentText)
        }
        Column(Modifier.weight(1f).padding(top = 3.dp), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text(text, style = MaterialTheme.typography.bodyLarge, color = Cp.colors.labelPrimary)
            picture?.invoke()
        }
    }
}

/** What the button on the other page looks like, before it is opened. A plain sketch, not the page's own picture. */
@Composable
private fun KeyPagePicture() {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(WelcomeColors.picturePaper).border(1.dp, Cp.colors.borderStrong, RoundedCornerShape(12.dp))
            .padding(horizontal = Space.md, vertical = Space.sm).clearAndSetSemantics {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(stringResource(R.string.welcome_picture_page), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = WelcomeColors.pictureInk)
        Text(
            stringResource(R.string.welcome_picture_button),
            Modifier.clip(CircleShape).background(WelcomeColors.pictureButton).padding(horizontal = Space.md, vertical = Space.xs),
            style = MaterialTheme.typography.labelMedium,
            color = WelcomeColors.onPictureButton,
        )
    }
}

/** What the key page knows. [words] is what the model itself said once it was connected; null while it is thinking. */
internal data class KeyUi(
    val key: String = "",
    val busy: Boolean = false,
    val note: String? = null,
    val connected: Boolean = false,
    val words: String? = null,
    val name: String = "",
)

internal class KeyActs(
    val paste: () -> Unit = {},
    val type: (String) -> Unit = {},
    val tryIt: () -> Unit = {},
    val reopen: () -> Unit = {},
    val other: () -> Unit = {},
    val later: () -> Unit = {},
    val name: (String) -> Unit = {},
    val next: () -> Unit = {},
)

@Composable
internal fun KeyPage(
    ui: KeyUi,
    acts: KeyActs,
) = WelcomePage(
    stringResource(if (ui.connected) R.string.welcome_key_done else R.string.welcome_key_title),
    stringResource(if (ui.connected) R.string.welcome_key_done_body else R.string.welcome_key_body),
    WelcomeFlow.progress(WelcomeStage.KEY),
    buttons = {
        when {
            ui.connected -> WelcomeButton(stringResource(R.string.welcome_next), onClick = acts.next)
            ui.key.isBlank() -> WelcomeButton(stringResource(R.string.welcome_key_paste), onClick = acts.paste)
            else -> WelcomeButton(stringResource(R.string.welcome_key_try), busy = ui.busy, onClick = acts.tryIt)
        }
        if (!ui.connected) {
            // A key that did not work must not lock anybody out: another service, or none for now.
            if (ui.note == null || ui.busy) {
                WelcomeLink(stringResource(R.string.welcome_key_reopen), acts.reopen)
            } else {
                WelcomeLink(stringResource(R.string.welcome_service_other), acts.other)
                WelcomeLink(stringResource(R.string.welcome_later), acts.later)
            }
        }
    },
) {
    if (ui.connected) {
        FirstWords(ui.words)
        OutlinedTextField(
            ui.name,
            acts.name,
            Modifier.fillMaxWidth().padding(top = Space.xl),
            label = { Text(stringResource(R.string.welcome_name)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
        )
    } else {
        OutlinedTextField(
            ui.key,
            acts.type,
            Modifier.fillMaxWidth(),
            enabled = !ui.busy,
            label = { Text(stringResource(R.string.welcome_key_field)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        )
        ui.note?.let {
            Text(
                it,
                Modifier.padding(top = Space.md).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
                color = if (ui.busy) Cp.colors.labelSecondary else Cp.colors.warn,
            )
        }
    }
}

/** The model's own first sentence, or the dots while it thinks of one. */
@Composable
private fun FirstWords(words: String?) {
    Box(Modifier.clip(Radius.lg).panelFill().panelLine(Radius.lg).padding(Space.lg).semantics { liveRegion = LiveRegionMode.Polite }) {
        if (words == null) ThinkingDots() else Text(words, style = MaterialTheme.typography.bodyLarge, color = Cp.colors.labelPrimary)
    }
}

@Composable
internal fun FirstJobPage(
    jobs: List<String>,
    /** Without a model nothing can answer yet: the page says where one is added. */
    connected: Boolean,
    onJob: (String) -> Unit,
    onHome: () -> Unit,
) = WelcomePage(
    stringResource(R.string.welcome_first_title),
    stringResource(if (connected) R.string.welcome_first_body else R.string.welcome_first_later),
    WelcomeFlow.progress(WelcomeStage.FIRST),
    buttons = { WelcomeButton(stringResource(R.string.welcome_first_home), onClick = onHome) },
) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
        if (connected) {
            jobs.forEach { job ->
                Text(
                    job,
                    Modifier.fillMaxWidth().clip(Radius.panel).panelFill().panelLine(Radius.panel)
                        .selectable(false, role = Role.Button) { onJob(job) }.heightIn(min = Space.touch).padding(Space.lg),
                    style = MaterialTheme.typography.titleMedium,
                    color = Cp.colors.labelPrimary,
                )
            }
        }
    }
}

/** The greeting under the face. */
@Composable
internal fun HelloWords(modifier: Modifier) {
    Column(modifier.padding(horizontal = Space.xl), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Text(
            stringResource(R.string.welcome_hello),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
            color = Cp.colors.labelPrimary,
            textAlign = TextAlign.Center,
        )
        Text(stringResource(R.string.welcome_hello_body), style = MaterialTheme.typography.bodyLarge, color = Cp.colors.labelSecondary, textAlign = TextAlign.Center)
    }
}
