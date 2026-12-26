package dev.clavent.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.clavent.R
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyText
import dev.clavent.tools.apps.InstalledApps
import dev.clavent.ui.theme.ClearBars
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.SayField
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A form's own window over the sheet it was opened from. What is written in it is lost only by going back. */
@Composable
internal fun FormWindow(
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) = Dialog(onBack, DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false, decorFitsSystemWindows = false)) {
    ClearBars()
    content()
}

/** The form's name and the way back, with [content] under it as it is. */
@Composable
private fun FormShell(
    title: String,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxSize().page().systemBarsPadding().imePadding()) {
        CpTopBar(title, leading = { CpIconButton(CpIcons.ArrowBack, stringResource(R.string.back), onBack, tint = Cp.colors.labelPrimary) })
        content()
    }
}

@Composable
internal fun FormBody(
    title: String,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) = FormShell(title, onBack) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Space.page).padding(top = Space.sm, bottom = Space.xxl),
        content = content,
    )
}

/** A form that is a page of its own. */
@Composable
internal fun FormPage(
    title: String,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) = FormWindow(onBack) { FormBody(title, onBack, content) }

/** One thing of a form: its [name] stays above the box, so it can be read when the box is full. */
@Composable
internal fun FormField(
    name: String,
    text: String,
    onText: (String) -> Unit,
    hint: String = name,
    lines: Int = 1,
    most: Int = 1,
    secret: Boolean = false,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
) {
    Column(Modifier.padding(top = Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Text(name, style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary)
        SayField(text, onText, hint, lines = lines, most = most, keyboard = keyboard, secret = secret)
    }
}

/** What the form is filled in for, at its end. */
@Composable
internal fun FormDone(
    text: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) = CpButton(text, onClick, Modifier.fillMaxWidth().padding(top = Space.xl), enabled = enabled)

/** Why the form was not taken. */
@Composable
internal fun FormTrouble(text: String) = Text(text, Modifier.padding(top = Space.md), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.error)

/** The apps of the phone to pick one from; [any] is the line that means none in particular. The labels are read off the main thread. */
@Composable
internal fun AppPickPage(
    onBack: () -> Unit,
    any: String? = null,
    allowed: (InstalledApps.App) -> Boolean = { true },
    onPick: (String?) -> Unit,
) {
    val context = LocalContext.current
    val apps by produceState<List<InstalledApps.App>?>(null) {
        value = withContext(Dispatchers.IO) { InstalledApps(context).launchable().filter(allowed) }
    }
    FormWindow(onBack) { AppPickBody(apps, any, onBack, onPick) }
}

@Composable
internal fun AppPickBody(
    apps: List<InstalledApps.App>?,
    any: String?,
    onBack: () -> Unit,
    onPick: (String?) -> Unit,
) = FormShell(stringResource(R.string.vault_pick_title), onBack) {
    var query by remember { mutableStateOf("") }
    val shown = apps.orEmpty().filter { query.isBlank() || it.label.contains(query.trim(), true) || it.packageName.contains(query.trim(), true) }
    Column(Modifier.fillMaxSize().padding(horizontal = Space.page).padding(top = Space.sm)) {
        SayField(query, { query = it }, stringResource(R.string.vault_search), most = 1)
        LazyColumn(Modifier.fillMaxSize().padding(top = Space.sm)) {
            if (any != null && query.isBlank()) item { MoneyLine(any, onClick = { onPick(null) }) }
            items(shown, key = { it.packageName }) { app -> MoneyLine(app.label, onClick = { onPick(app.packageName) }) }
            if (apps != null && shown.isEmpty()) item { MoneyText(stringResource(R.string.app_pick_none, query.trim())) }
        }
    }
}
