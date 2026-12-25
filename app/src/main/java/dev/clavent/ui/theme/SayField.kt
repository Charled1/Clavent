package dev.clavent.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

/** Where the user writes in their own words: one soft box that says what belongs in it until something is written. */
@Composable
fun SayField(
    text: String,
    onText: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    lines: Int = 1,
    most: Int = 4,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    actions: KeyboardActions = KeyboardActions.Default,
    /** A password or a key: covered, never offered to the keyboard's dictionary. */
    secret: Boolean = false,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val c = Cp.colors
    Row(
        modifier.fillMaxWidth().heightIn(min = 52.dp).clip(Radius.lg).background(c.bgModule).padding(start = Space.lg, end = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).padding(vertical = Space.md), contentAlignment = Alignment.TopStart) {
            if (text.isEmpty()) Text(hint, style = MaterialTheme.typography.bodyLarge, color = c.labelTertiary)
            BasicTextField(
                text,
                onText,
                Modifier.fillMaxWidth().semantics { contentDescription = hint },
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.labelPrimary),
                cursorBrush = SolidColor(c.accent),
                minLines = lines,
                maxLines = maxOf(lines, most),
                singleLine = most == 1,
                keyboardOptions = if (secret) KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false) else keyboard,
                visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardActions = actions,
            )
        }
        trailing()
    }
}
