package dev.clavent.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.settings.AppSettings.Look
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Looks
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page

internal fun lookName(look: Look): Int =
    when (look) {
        Look.CLAVENT -> R.string.app_name
        Look.GLASS -> R.string.look_glass
        Look.PLAIN -> R.string.look_plain
        Look.NOTEBOOK -> R.string.look_notebook
        Look.CONTRAST -> R.string.look_contrast
    }

private fun lookSays(look: Look): Int =
    when (look) {
        Look.CLAVENT -> R.string.look_clavent_says
        Look.GLASS -> R.string.look_glass_says
        Look.PLAIN -> R.string.look_plain_says
        Look.NOTEBOOK -> R.string.look_notebook_says
        Look.CONTRAST -> R.string.look_contrast_says
    }

/** Every look as a piece of chat drawn with its own colours, corners and letters. A tap changes the app at once. */
@Composable
internal fun LookChoices(
    chosen: Look,
    dark: Boolean,
    onPick: (Look) -> Unit,
) = Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(Space.md)) {
    Look.entries.forEach { look ->
        val on = look == chosen
        val style = Looks.of(look)
        val shape = style.corners.panel
        Column(
            Modifier.fillMaxWidth().clip(shape).border(if (on) 2.dp else 1.dp, if (on) Cp.colors.accent else Cp.colors.border, shape)
                .selectable(on, role = Role.RadioButton) { onPick(look) },
        ) {
            LookSample(look, dark)
            Row(Modifier.fillMaxWidth().background(Cp.colors.bgModule).padding(Space.md), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(lookName(look)), style = MaterialTheme.typography.titleMedium, color = Cp.colors.labelPrimary)
                    Text(stringResource(lookSays(look)), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
                }
                if (on) Icon(CpIcons.Check, null, Modifier.size(20.dp), tint = Cp.colors.accentText)
            }
        }
    }
}

@Composable
private fun LookSample(
    look: Look,
    dark: Boolean,
) {
    val style = Looks.of(look)
    val c = style.colors(dark)
    Column(
        Modifier.fillMaxWidth().page(style, c).padding(Space.md).clearAndSetSemantics {},
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Text(
            stringResource(R.string.look_sample_you),
            Modifier.align(Alignment.End).clip(style.corners.bubble).background(c.bubble).padding(horizontal = Space.md, vertical = Space.sm),
            style = style.type.bodyLarge,
            color = c.labelPrimary,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text(stringResource(R.string.look_sample_reply), Modifier.weight(1f), style = style.type.bodyLarge, color = c.labelPrimary)
            Box(Modifier.size(36.dp).clip(CircleShape).background(c.brand), Alignment.Center) { Icon(CpIcons.Mic, null, Modifier.size(18.dp), tint = c.onBrand) }
        }
    }
}
