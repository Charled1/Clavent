package dev.clavent.ui.theme

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp

/** A word of a sentence that opens its own choice when it is tapped. */
class SentenceWord(
    val text: String,
    val onClick: () -> Unit,
)

private val slot = Regex("""%(\d)\${'$'}s""")

/** [template] with its `%1$s` places filled by [words]; returns the text and where each word stands in it. */
internal fun sentence(
    template: String,
    words: List<SentenceWord>,
    link: Color,
): Pair<AnnotatedString, List<IntRange>> {
    val ranges = mutableListOf<IntRange>()
    val text =
        buildAnnotatedString {
            var from = 0
            slot.findAll(template).forEach { m ->
                append(template.substring(from, m.range.first))
                from = m.range.last + 1
                val word = words.getOrNull(m.groupValues[1].toInt() - 1) ?: return@forEach
                val start = length
                withLink(LinkAnnotation.Clickable(word.text, TextLinkStyles(SpanStyle(color = link))) { word.onClick() }) { append(word.text) }
                if (length > start) ranges += start until length
            }
            append(template.substring(from))
        }
    return text to ranges
}

/** A setting said as a sentence: the words the user can change are in the accent colour, dotted underneath. */
@Composable
fun WordSentence(
    template: String,
    words: List<SentenceWord>,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Cp.colors.labelSecondary,
) {
    val link = Cp.colors.accentText
    val (text, ranges) = sentence(template, words, link)
    DottedText(text, ranges, link, style, modifier, color)
}

/** [text] with a dotted line under each of [ranges]. */
@Composable
fun DottedText(
    text: AnnotatedString,
    ranges: List<IntRange>,
    dots: Color,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Cp.colors.labelSecondary,
) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text,
        modifier.drawBehind {
            // The layout of the previous text can still be here for one frame.
            layout?.takeIf { it.layoutInput.text.text == text.text }?.let { l -> ranges.forEach { dots(l, it, dots) } }
        },
        style = style,
        color = color,
        onTextLayout = { layout = it },
    )
}

/** The ways a word can go, opened in place under its sentence; [chosen] is the one in force, -1 for none. */
@Composable
fun WordChoices(
    choices: List<String>,
    chosen: Int,
    modifier: Modifier = Modifier,
    onPick: (Int) -> Unit,
) {
    val c = Cp.colors
    Column(modifier) {
        choices.forEachIndexed { i, choice ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = Space.touch).selectable(i == chosen, role = Role.RadioButton) { onPick(i) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    choice.replaceFirstChar { it.uppercase() },
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (i == chosen) c.accentText else c.labelPrimary,
                )
                if (i == chosen) Icon(CpIcons.Check, null, Modifier.size(18.dp), tint = c.accentText)
            }
        }
    }
}

private fun DrawScope.dots(
    layout: TextLayoutResult,
    word: IntRange,
    color: Color,
) {
    (layout.getLineForOffset(word.first)..layout.getLineForOffset(word.last)).forEach { line ->
        val a = maxOf(word.first, layout.getLineStart(line))
        val b = minOf(word.last, layout.getLineEnd(line, visibleEnd = true) - 1)
        if (b < a) return@forEach
        val y = layout.getLineBaseline(line) + 5.dp.toPx()
        drawLine(
            color.copy(alpha = 0.7f),
            Offset(layout.getBoundingBox(a).left, y),
            Offset(layout.getBoundingBox(b).right, y),
            1.6.dp.toPx(),
            StrokeCap.Round,
            PathEffect.dashPathEffect(floatArrayOf(0.1f, 4.dp.toPx())),
        )
    }
}
