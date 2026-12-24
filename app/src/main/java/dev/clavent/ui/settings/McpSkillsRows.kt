package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.chat.Skill
import dev.clavent.chat.SkillDrafts
import dev.clavent.chat.SkillLibraryItem
import dev.clavent.mcp.PhoneMcpEndpoint
import dev.clavent.mcp.RemoteMcpServer
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import java.io.File

/** The skill actions the skills block needs, bundled so the block stays under the parameter limit. */
internal data class SkillActions(
    val onToggle: (String, Boolean) -> Unit,
    val onAdd: () -> Unit,
    val onView: (String) -> Unit,
    val onImported: () -> Unit,
)

/** The phone's own server: whether it runs and where, token rotation, and the copies for a computer behind one line. */
@Composable
internal fun PhoneServerCard(onRotateToken: () -> Unit) {
    val context = LocalContext.current
    PhoneServerLines(PhoneMcpEndpoint.readPort(File(context.filesDir, PhoneMcpEndpoint.FILE_NAME)), onRotateToken) { PcConnectRows(it) }
}

@Composable
internal fun PhoneServerLines(
    boundPort: Int?,
    onRotateToken: () -> Unit,
    computer: @Composable (Int?) -> Unit,
) {
    PlainSection(stringResource(R.string.mcp_phone_header)) {
        PlainState(
            stringResource(R.string.security_phone_tools),
            if (boundPort != null) stringResource(R.string.server_running, boundPort) else stringResource(R.string.server_not_running),
            warn = boundPort == null,
        )
        DiagFold(stringResource(R.string.pc_connect_title), stringResource(R.string.mcp_computer_detail)) { computer(boundPort) }
        RotateTokenRow(onConfirm = onRotateToken)
    }
}

/** One extra server: its name and address open what can be done with it, its switch is the enabled flag. */
@Composable
internal fun RemoteServerRow(
    server: RemoteMcpServer,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit,
    onClick: () -> Unit,
) {
    var open by remember(server.id) { mutableStateOf(false) }
    val broken = server.invalidReason != null
    Column(Modifier.fillMaxWidth()) {
        PlainOpenSwitch(
            server.name,
            if (broken) stringResource(R.string.mcp_server_unavailable, server.url) else serverHostLabel(server.url),
            server.enabled.takeIf { !broken },
            enabled,
            onToggle,
        ) { open = !open }
        if (open) {
            Column(Modifier.padding(start = Space.lg)) {
                PlainActs {
                    DiagGo(stringResource(R.string.mcp_server_edit), enabled = enabled, onClick = onClick)
                    if (enabled) MoneyGo(stringResource(R.string.remove), Modifier, Cp.colors.error, onDelete)
                }
            }
        }
        HorizontalDivider(color = Cp.colors.border)
    }
}

/** One skill: what it does, where it came from and what it may touch open its preview; its switch turns it on and off. */
@Composable
internal fun SkillRow(
    skill: Skill,
    meta: SkillLibraryItem? = null,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    onView: () -> Unit,
) {
    PlainOpenSwitch(skill.name, skillDetail(skill.description, meta), skill.enabled, enabled, onToggle, onView)
    HorizontalDivider(color = Cp.colors.border)
}

/** One proposed skill: tapping it previews the full text before any activation. Always tappable. */
@Composable
internal fun DraftRow(
    draft: SkillDrafts.Draft,
    meta: SkillLibraryItem? = null,
    last: Boolean = false,
    onClick: () -> Unit,
) = PlainDoor(draft.name, skillDetail(draft.description, meta), last, onClick)

@Composable
private fun skillDetail(
    description: String?,
    meta: SkillLibraryItem?,
): String? = listOfNotNull(description?.ifBlank { null }, meta?.let { skillOrigin(it) }).joinToString("\n").ifEmpty { null }
