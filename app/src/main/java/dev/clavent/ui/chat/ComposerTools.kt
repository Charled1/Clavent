package dev.clavent.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.policy.WorkMode
import dev.clavent.engine.of
import dev.clavent.ui.effortLabel
import dev.clavent.ui.settings.SettingsPage
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space

/** What the composer lets its toolbar do (the pickers live in the composer). */
class ComposerActions(
    val pickImage: () -> Unit,
    val pickFile: () -> Unit,
    val enabled: Boolean,
    /** E1: system camera into a private cache file; the shot becomes an attachment. */
    val takePhoto: () -> Unit = {},
    /** E1: a content URI (clipboard) imported like a picked file. */
    val attach: (android.net.Uri) -> Unit = {},
    /** E1: rewrites the draft (the "+" sheet's inserts); never sends. */
    val edit: ((String) -> String) -> Unit = {},
)

/**
 * The quiet line under the field: when Clavent asks, and the embedded dsh provider/model/effort picker.
 * [openSecurity] opens Settings › Security and approvals (the shield's full-approval link); null hides it.
 */
@Composable
fun MainComposerTools(
    app: ClaventApp,
    openSecurity: (() -> Unit)? = null,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        WorkModeButton(app, openSecurity)
        DshModelPicker(app)
    }
}

/**
 * The open dsh chat's own model (D.13): picking here changes this chat only, without restarting the engine. A chat
 * with no choice of its own follows Settings; a custom one is marked and can go back to the default.
 */
@Composable
private fun DshModelPicker(app: ClaventApp) {
    val run by app.chat.current.collectAsState()
    val saved by run.routeFlow.collectAsState()
    val defaultProvider by app.settings.dshProvider.collectAsState()
    val defaultModel by app.settings.dshModel.collectAsState()
    val defaultEffort by app.settings.dshEffort.collectAsState()
    val custom by app.dshProviders.custom.collectAsState()
    val modelOverrides by app.dshProviders.modelOverrides.collectAsState()
    val definitions = remember(custom, modelOverrides) { app.dshProviders.catalog().definitions() }
    val eff = remember(run, saved, defaultProvider, defaultModel, defaultEffort, definitions) { run.route() }
    val provider = eff.route.provider
    val model = eff.route.model
    val thinking by app.thinkLevels.all.collectAsState()
    val levels = thinking.of(eff.route)
    val effort = levels.fitting(eff.route.effort)
    var open by remember { mutableStateOf(false) }
    val account = stringResource(R.string.dsh_account)
    val route = "${providerName(provider, definitions, account)} · $model"
    val text = if (effort.isBlank()) route else "$route · ${effortLabel(effort)}"
    val description =
        if (eff.custom) stringResource(R.string.chat_route_custom, text) else stringResource(R.string.chat_model_effort, text)

    // A level the newly picked model does not have goes back to the model's own way.
    fun pick(route: dev.clavent.engine.DshRoute) {
        run.setRoute(route.copy(effort = thinking.of(route).fitting(route.effort).ifBlank { null }))
        open = false
    }
    Box {
        Row(
            Modifier.heightIn(min = Space.touch).widthIn(max = 160.dp).clip(Radius.md)
                .clickable(role = Role.DropdownList, onClickLabel = description) { open = true }
                .padding(horizontal = Space.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (eff.custom) {
                Box(
                    Modifier.padding(end = Space.xs).size(6.dp)
                        .background(Cp.colors.accent, androidx.compose.foundation.shape.CircleShape),
                )
            }
            Text(
                model.substringAfterLast('/').ifBlank { stringResource(R.string.cl_model) },
                Modifier.widthIn(max = 120.dp),
                style = MaterialTheme.typography.labelLarge,
                color = Cp.colors.labelSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(CpIcons.ChevronDown, null, Modifier.size(16.dp), tint = Cp.colors.labelTertiary)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            MenuHeader(text)
            MenuHeader(stringResource(R.string.dsh_provider))
            PickItem(account, provider == dev.clavent.engine.DshRoute.DEFAULT.provider) {
                pick(dev.clavent.engine.DshRoute(dev.clavent.engine.DshRoute.DEFAULT.provider, dev.clavent.engine.DshRoute.DEFAULT.model, eff.route.effort))
            }
            definitions.filter { !it.requiresKey || app.dshProviders.hasKey(it.id) }.forEach { spec ->
                PickItem(spec.displayName, spec.id == provider) {
                    val m = if (spec.models.any { it == model }) model else spec.models.firstOrNull() ?: model
                    pick(dev.clavent.engine.DshRoute(spec.id, m, eff.route.effort))
                }
            }
            HorizontalDivider(color = Cp.colors.border)
            MenuHeader(stringResource(R.string.dsh_model))
            (definitions.firstOrNull { it.id == provider }?.models ?: listOf(dev.clavent.engine.DshRoute.DEFAULT.model)).forEach { id ->
                PickItem(id, id == model) { pick(eff.route.copy(model = id)) }
            }
            HorizontalDivider(color = Cp.colors.border)
            MenuHeader(stringResource(R.string.dsh_effort))
            if (levels.ids.isEmpty()) {
                DropdownMenuItem(text = { Text(stringResource(R.string.model_say_effort_none)) }, enabled = false, onClick = {})
            } else {
                (listOf("") + levels.ids).forEach { id -> PickItem(effortLabel(id), id == effort) { pick(eff.route.copy(effort = id.ifBlank { null })) } }
            }
            if (eff.custom) {
                HorizontalDivider(color = Cp.colors.border)
                DropdownMenuItem(text = { Text(stringResource(R.string.chat_route_reset)) }, onClick = {
                    run.setRoute(null)
                    open = false
                })
            }
        }
    }
}

/** The provider's own name as Settings shows it, never its id; the built-in route is the user's [account]. */
internal fun providerName(
    id: String,
    definitions: List<dev.clavent.engine.ProviderSpec>,
    account: String,
): String =
    when (id) {
        dev.clavent.engine.DshRoute.DEFAULT.provider -> account
        else -> definitions.firstOrNull { it.id == id }?.displayName ?: id
    }

/** One choice of the picker; the one in use carries the check. */
@Composable
internal fun PickItem(
    name: String,
    chosen: Boolean,
    onPick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(name) },
        modifier = Modifier.semantics { selected = chosen },
        trailingIcon = { if (chosen) Icon(CpIcons.Check, null, Modifier.size(18.dp), tint = Cp.colors.accent) },
        onClick = onPick,
    )
}

@Composable
internal fun PlusMenu(
    app: ClaventApp,
    actions: ComposerActions,
) {
    var open by remember { mutableStateOf(false) }
    CpIconButton(CpIcons.Plus, stringResource(R.string.chat_more), { open = true }, enabled = actions.enabled)
    if (open) PlusSheet(app, actions) { open = false }
}

/**
 * The shield's effective approval label: full approval is global and wins;
 * the work mode matters only while it is off.
 */
internal fun shieldLabelRes(
    mode: WorkMode,
    full: Boolean,
): Int =
    when {
        full -> R.string.full_approval_label
        mode == WorkMode.AUTONOMOUS -> R.string.work_mode_autonomous
        else -> R.string.work_mode_ask
    }

@Composable
private fun WorkModeButton(
    app: ClaventApp,
    openSecurity: (() -> Unit)?,
) {
    val mode by app.settings.workMode.collectAsState()
    val full by app.approvals.fullActive.collectAsState()
    val autonomous = mode == dev.clavent.policy.WorkMode.AUTONOMOUS
    var open by remember { mutableStateOf(false) }
    val label = stringResource(shieldLabelRes(mode, full))
    Box {
        ToolLine(CpIcons.Shield, label, if (full || autonomous) Cp.colors.accentText else Cp.colors.labelSecondary) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (full) {
                Text(
                    stringResource(R.string.security_mode_full_desc),
                    Modifier.padding(horizontal = Space.lg, vertical = Space.sm),
                    style = MaterialTheme.typography.bodySmall,
                    color = Cp.colors.labelSecondary,
                )
                if (openSecurity != null) {
                    DropdownMenuItem(
                        text = { Text(stringResource(SettingsPage.SECURITY.title)) },
                        trailingIcon = {
                            Icon(CpIcons.ChevronRight, null, Modifier.size(Space.lg), tint = Cp.colors.accentText)
                        },
                        onClick = {
                            open = false
                            openSecurity()
                        },
                    )
                }
                HorizontalDivider(color = Cp.colors.border)
            }
            WorkMode.entries.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            stringResource(if (option == WorkMode.AUTONOMOUS) R.string.work_mode_autonomous else R.string.work_mode_ask),
                        )
                    },
                    trailingIcon = { if (option == mode) Icon(CpIcons.Check, null, Modifier.size(18.dp), tint = Cp.colors.accent) },
                    onClick = {
                        app.setWorkMode(option)
                        open = false
                    },
                )
            }
        }
    }
}

/** One quiet entry of the line: an icon and what is set now. */
@Composable
internal fun ToolLine(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    tint: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
) {
    Row(
        Modifier.heightIn(min = Space.touch).clip(Radius.md).clickable(role = Role.DropdownList, onClick = onClick).padding(horizontal = Space.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        Icon(icon, null, Modifier.size(16.dp), tint = tint)
        Text(text, style = MaterialTheme.typography.labelLarge, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun MenuHeader(text: String) =
    Text(
        text,
        Modifier.padding(horizontal = Space.lg, vertical = Space.sm),
        style = MaterialTheme.typography.labelMedium,
        color = Cp.colors.labelTertiary,
    )
