package dev.clavent.ui.setup

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.setup.ShizukuCheck
import dev.clavent.setup.hasWirelessDebugging
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.readableOn

/** The accessibility consent: one checkbox the user understands before anything is turned on. */
@Composable
internal fun SetupConsentCard(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth()
            .toggleable(checked, role = Role.Checkbox, onValueChange = onCheckedChange)
            .heightIn(min = Space.touch).padding(vertical = Space.md),
        horizontalArrangement = Arrangement.spacedBy(Space.md),
        verticalAlignment = Alignment.Top,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Column(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            Text(
                stringResource(R.string.setup_a11y_consent_body),
                style = MaterialTheme.typography.bodyMedium,
                color = c.labelPrimary,
            )
            Text(
                stringResource(R.string.setup_a11y_consent_note),
                style = MaterialTheme.typography.bodySmall,
                color = c.labelSecondary,
            )
        }
    }
}

/** Collapsed-by-default self-ADB fallback (Stitch 20 info row); expanded it is [selfAdbFallbackEntry] itself. */
@Composable
internal fun SetupSelfAdbSection() {
    val c = Cp.colors
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = Space.touch).clickable(
                role = Role.Button,
                onClickLabel = stringResource(R.string.setup_selfadb_collapsed),
            ) { expanded = !expanded }.padding(vertical = Space.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            Icon(CpIcons.Info, null, Modifier.size(20.dp), tint = c.labelTertiary)
            Text(
                stringResource(R.string.setup_selfadb_collapsed),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = c.labelSecondary,
            )
            Icon(
                CpIcons.ChevronDown,
                null,
                Modifier.size(18.dp).graphicsLayer { rotationZ = if (expanded) CHEVRON_FLIP_DEGREES else 0f },
                tint = c.labelTertiary,
            )
        }
        if (expanded) selfAdbFallbackEntry()
    }
}

/** One Shizuku tick (Tasarım 5b); the wireless debugging line carries the HyperOS note. */
@Composable
internal fun SetupCheckLine(
    check: ShizukuCheck,
    ok: Boolean,
) {
    val c = Cp.colors
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        if (ok) {
            Box(Modifier.size(20.dp).clip(CircleShape).background(c.success), contentAlignment = Alignment.Center) {
                Icon(CpIcons.Check, null, Modifier.size(12.dp), tint = readableOn(c.success))
            }
        } else {
            Box(Modifier.size(20.dp).border(1.5.dp, c.borderStrong, CircleShape))
        }
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(
                    when (check) {
                        ShizukuCheck.INSTALLED -> R.string.setup_check_installed
                        ShizukuCheck.DEV_OPTIONS -> R.string.setup_check_dev
                        ShizukuCheck.WIRELESS_DEBUG -> R.string.setup_check_wifi
                        ShizukuCheck.STARTED -> R.string.setup_check_started
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = if (ok) c.labelSecondary else c.labelPrimary,
            )
            if (!ok && check == ShizukuCheck.WIRELESS_DEBUG) {
                Text(
                    stringResource(if (hasWirelessDebugging()) R.string.setup_check_wifi_hint else R.string.setup_check_wifi_none),
                    style = MaterialTheme.typography.labelSmall,
                    color = c.labelTertiary,
                )
            }
        }
    }
}

private const val CHEVRON_FLIP_DEGREES = 180f
