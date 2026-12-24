package dev.clavent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.hairline

/** The Markdown Claude writes in replies: blocks are paragraphs, headings, list items, quotes and fenced code. */
sealed interface MdBlock {
    data class Para(val text: String) : MdBlock

    data class Heading(val level: Int, val text: String) : MdBlock

    data class Item(val marker: String, val text: String, val indent: Int) : MdBlock

    data class Quote(val text: String) : MdBlock

    /** [lang]: the fence's info string ("kotlin"), empty when none was given. */
    data class Code(val text: String, val lang: String = "") : MdBlock

    data object Rule : MdBlock

    /** A GitHub pipe table: every row padded to the header's width. */
    data class Table(val header: List<String>, val rows: List<List<String>>) : MdBlock
}

/** Blocks parsed from one source, plus the settled prefix a streaming parser may keep. */
data class MarkdownParse(
    val blocks: List<MdBlock>,
    val settledChars: Int,
    val settledBlocks: Int,
)

object Markdown {
    private val heading = Regex("^(#{1,6})\\s+(.*)$")
    private val bullet = Regex("^(\\s*)[-*+]\\s+(.*)$")
    private val numbered = Regex("^(\\s*)(\\d+[.)])\\s+(.*)$")
    private val rule = Regex("^\\s*([-*_])(\\s*\\1){2,}\\s*$")
    private val tableSep = Regex("^\\s*\\|?\\s*:?-{1,}:?\\s*(\\|\\s*:?-{1,}:?\\s*)*\\|?\\s*$")

    /** One normalized line: [start] is its offset in the source, [terminated] its line break exists. */
    private data class SrcLine(
        val text: String,
        val start: Int,
        val terminated: Boolean,
    )

    /** What the previous line was consumed as; decides whether a boundary after it is settled. */
    private enum class Boundary { NONE, PLAIN, TABLE, CODE_CLOSE }

    private fun cells(line: String): List<String> = line.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }

    fun blocks(src: String): List<MdBlock> {
        return parse(src.replace("\r\n", "\n")).blocks
    }

    /**
     * Parses already-normalized [src] (no "\r\n") and reports the longest settled prefix:
     * a line boundary where no paragraph, code fence or table is open and appending text
     * cannot change the blocks before it (see [boundarySafe]). Blocks at or after
     * [MarkdownParse.settledBlocks] may still grow.
     */
    internal fun parse(src: String): MarkdownParse {
        val lines = srcLines(src)
        val texts = lines.map { it.text }
        val out = mutableListOf<MdBlock>()
        val para = mutableListOf<String>()

        fun flush() {
            if (para.isNotEmpty()) out += MdBlock.Para(para.joinToString("\n").trim())
            para.clear()
        }
        var settledChars = 0
        var settledBlocks = 0
        var boundary = Boundary.NONE
        var prevLine = ""
        var i = 0
        while (i < lines.size) {
            val current = lines[i]
            val line = current.text
            if (boundarySafe(para.isEmpty(), boundary, prevLine, current)) {
                settledChars = current.start
                settledBlocks = out.size
            }
            if (line.trimStart().startsWith("```")) {
                flush()
                i = fenceBlock(lines, i, out)
                boundary = Boundary.CODE_CLOSE
                prevLine = texts[i - 1]
                continue
            }
            if (isTableStart(line, texts, i)) {
                flush()
                i = tableBlock(lines, i, out)
                boundary = Boundary.TABLE
                prevLine = texts[i - 1]
                continue
            }
            val special = specialLine(line)
            if (special != null) {
                flush()
                out += special
                i++
                boundary = Boundary.PLAIN
                prevLine = line
                continue
            }
            if (line.isBlank()) {
                flush()
                i++
                boundary = Boundary.PLAIN
                prevLine = line
                continue
            }
            para += line
            i++
            boundary = Boundary.PLAIN
            prevLine = line
        }
        flush()
        return MarkdownParse(out, settledChars, settledBlocks)
    }

    /** Consumes the fenced code block opening at [start]; returns the line after its closing fence. */
    private fun fenceBlock(
        lines: List<SrcLine>,
        start: Int,
        out: MutableList<MdBlock>,
    ): Int {
        val lang = lines[start].text.trim().trimStart('`').trim().substringBefore(' ').take(20)
        val code = StringBuilder()
        var i = start + 1
        while (i < lines.size && !lines[i].text.trimStart().startsWith("```")) {
            code.appendLine(lines[i].text)
            i++
        }
        out += MdBlock.Code(code.toString().trimEnd(), lang)
        return if (i < lines.size) i + 1 else i
    }

    /** Consumes the pipe table whose header is at [start]; returns its first non-row line. */
    private fun tableBlock(
        lines: List<SrcLine>,
        start: Int,
        out: MutableList<MdBlock>,
    ): Int {
        val header = cells(lines[start].text)
        val rows = mutableListOf<List<String>>()
        var i = start + 2
        while (i < lines.size && '|' in lines[i].text && lines[i].text.isNotBlank()) {
            val c = cells(lines[i].text)
            rows += List(header.size) { c.getOrElse(it) { "" } }
            i++
        }
        out += MdBlock.Table(header, rows)
        return i
    }

    private fun isTableStart(
        line: String,
        lines: List<String>,
        i: Int,
    ): Boolean = '|' in line && i + 1 < lines.size && '|' in lines[i + 1] && tableSep.matches(lines[i + 1])

    /** The single-line block [line] is (heading, rule, item, quote), in parse order, or null. */
    private fun specialLine(line: String): MdBlock? {
        val headingMatch = heading.matchEntire(line)
        val bulletMatch = bullet.matchEntire(line)
        val numberedMatch = numbered.matchEntire(line)
        val block =
            if (headingMatch != null) {
                MdBlock.Heading(headingMatch.groupValues[1].length, headingMatch.groupValues[2])
            } else if (rule.matches(line)) {
                MdBlock.Rule
            } else if (bulletMatch != null) {
                MdBlock.Item("•", bulletMatch.groupValues[2], bulletMatch.groupValues[1].length / 2)
            } else if (numberedMatch != null) {
                MdBlock.Item(
                    numberedMatch.groupValues[2],
                    numberedMatch.groupValues[3],
                    numberedMatch.groupValues[1].length / 2,
                )
            } else if (line.startsWith(">")) {
                MdBlock.Quote(line.removePrefix(">").trim())
            } else {
                null
            }
        return block
    }

    /**
     * Whether the boundary before [current] is settled: no paragraph is open ([paraEmpty])
     * and [prevLine] was consumed as [kind]. A table could still absorb [current] as a row,
     * and a pipe-bearing plain line could still become a table header if [current] grows
     * into a separator row, so both stay unsettled until [current] is terminated and proves
     * not to be either.
     */
    private fun boundarySafe(
        paraEmpty: Boolean,
        kind: Boundary,
        prevLine: String,
        current: SrcLine,
    ): Boolean {
        if (!paraEmpty) return false
        val row = '|' in current.text && current.text.isNotBlank()
        val separator = '|' in current.text && tableSep.matches(current.text)
        return when (kind) {
            Boundary.NONE, Boundary.CODE_CLOSE -> true
            Boundary.TABLE -> current.terminated && !row
            Boundary.PLAIN -> '|' !in prevLine || (current.terminated && !separator)
        }
    }

    /** Lines of [src] with offsets; a trailing line break yields a final unterminated empty line. */
    private fun srcLines(src: String): List<SrcLine> {
        val out = mutableListOf<SrcLine>()
        var start = 0
        var i = 0
        while (i < src.length) {
            val c = src[i]
            if (c == '\n' || c == '\r') {
                val breakLength = if (c == '\r' && i + 1 < src.length && src[i + 1] == '\n') 2 else 1
                out += SrcLine(src.substring(start, i), start, true)
                i += breakLength
                start = i
            } else {
                i++
            }
        }
        out += SrcLine(src.substring(start), start, false)
        return out
    }

    /** Inline marks: **bold**, *italic* / _italic_, `code`, ~~strike~~ and [text](url). */
    fun inline(
        src: String,
        codeBg: Color,
        link: Color,
    ): AnnotatedString =
        buildAnnotatedString {
            var i = 0

            fun closes(
                token: String,
                from: Int,
            ) = src.indexOf(token, from).takeIf { it > from }
            while (i < src.length) {
                val c = src[i]
                when {
                    c == '\\' && i + 1 < src.length -> {
                        append(src[i + 1])
                        i += 2
                    }
                    c == '`' -> {
                        val end = closes("`", i + 1)
                        if (end == null) {
                            append(c)
                            i++
                        } else {
                            withStyle(
                                SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg),
                            ) { append(src.substring(i + 1, end)) }
                            i = end + 1
                        }
                    }
                    src.startsWith("**", i) || src.startsWith("__", i) -> {
                        val token = src.substring(i, i + 2)
                        val end = closes(token, i + 2)
                        if (end == null) {
                            append(token)
                            i += 2
                        } else {
                            withStyle(
                                SpanStyle(fontWeight = FontWeight.SemiBold),
                            ) { append(inline(src.substring(i + 2, end), codeBg, link)) }
                            i = end + 2
                        }
                    }
                    src.startsWith("~~", i) -> {
                        val end = closes("~~", i + 2)
                        if (end == null) {
                            append("~~")
                            i += 2
                        } else {
                            withStyle(
                                SpanStyle(textDecoration = TextDecoration.LineThrough),
                            ) { append(inline(src.substring(i + 2, end), codeBg, link)) }
                            i = end + 2
                        }
                    }
                    (c == '*' || c == '_') && i + 1 < src.length && !src[i + 1].isWhitespace() &&
                        // snake_case and 2*3 are not emphasis.
                        (i == 0 || !src[i - 1].isLetterOrDigit()) -> {
                        val end =
                            closes(c.toString(), i + 1)?.takeIf {
                                    e ->
                                !src[e - 1].isWhitespace() && (e + 1 >= src.length || !src[e + 1].isLetterOrDigit())
                            }
                        if (end == null) {
                            append(c)
                            i++
                        } else {
                            withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(inline(src.substring(i + 1, end), codeBg, link)) }
                            i = end + 1
                        }
                    }
                    c == '[' -> {
                        val close = src.indexOf("](", i)
                        val end = if (close > i) src.indexOf(')', close) else -1
                        if (close > i && end > close && '\n' !in src.substring(i, end)) {
                            val url = src.substring(close + 2, end)
                            pushLink(
                                LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(color = link, textDecoration = TextDecoration.Underline))),
                            )
                            append(src.substring(i + 1, close))
                            pop()
                            i = end + 1
                        } else {
                            append(c)
                            i++
                        }
                    }
                    else -> {
                        append(c)
                        i++
                    }
                }
            }
        }
}

/** Renders Claude's Markdown reply (the chat and the bubble panel). */
@Composable
fun MarkdownText(
    text: String,
    modifier: Modifier = Modifier,
) {
    val stream = remember { MarkdownStream() }
    val blocks = remember(text) { stream.update(text) }
    val codeBg = Cp.colors.codeBlock
    val link = Cp.colors.accent
    val body = MaterialTheme.typography.bodyLarge
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEachIndexed { index, b ->
            key(index) {
                when (b) {
                    is MdBlock.Para ->
                        Text(
                            remember(b.text, codeBg, link) { Markdown.inline(b.text, codeBg, link) },
                            style = body,
                            color = Cp.colors.labelPrimary,
                        )
                    is MdBlock.Heading ->
                        Text(
                            remember(b.text, codeBg, link) { Markdown.inline(b.text, codeBg, link) },
                            Modifier.padding(top = 4.dp),
                            style = if (b.level <= 2) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = Cp.colors.labelPrimary,
                        )
                    is MdBlock.Item ->
                        androidx.compose.foundation.layout.Row(Modifier.padding(start = (b.indent * 16).dp)) {
                            Text(
                                b.marker,
                                Modifier.padding(end = 8.dp),
                                style = body,
                                color = Cp.colors.labelTertiary,
                            )
                            Text(
                                remember(b.text, codeBg, link) { Markdown.inline(b.text, codeBg, link) },
                                style = body,
                                color = Cp.colors.labelPrimary,
                            )
                        }
                    is MdBlock.Quote ->
                        Text(
                            remember(b.text, codeBg, link) { Markdown.inline(b.text, codeBg, link) },
                            Modifier
                                .padding(start = 4.dp)
                                .background(Cp.colors.bgLayer1)
                                .padding(start = 10.dp, top = 2.dp, bottom = 2.dp),
                            style = body,
                            color = Cp.colors.labelSecondary,
                        )
                    is MdBlock.Code ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(Radius.md)
                                .background(codeBg)
                                .hairline(Radius.md, Cp.colors.border),
                        ) {
                            val ctx = androidx.compose.ui.platform.LocalContext.current
                            androidx.compose.foundation.layout.Row(
                                Modifier.fillMaxWidth().padding(start = 12.dp),
                                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                            ) {
                                Text(
                                    b.lang.ifBlank {
                                        androidx.compose.ui.res.stringResource(dev.clavent.R.string.code_label)
                                    },
                                    Modifier.weight(1f),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Cp.colors.labelTertiary,
                                )
                                dev.clavent.ui.theme.CpIconButton(
                                    dev.clavent.ui.theme.CpIcons.Copy,
                                    androidx.compose.ui.res.stringResource(dev.clavent.R.string.msg_copy),
                                    onClick = { copyText(ctx, b.text) },
                                    visibleSize = 32.dp,
                                    tint = Cp.colors.labelTertiary,
                                    haptic = true,
                                )
                            }
                            Text(
                                b.text,
                                Modifier.fillMaxWidth().horizontalScroll(
                                    rememberScrollState(),
                                ).padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = Cp.colors.labelSecondary,
                                softWrap = false,
                            )
                        }
                    MdBlock.Rule -> androidx.compose.material3.HorizontalDivider(color = Cp.colors.border)
                    is MdBlock.Table -> MdTable(b, codeBg, link)
                }
            }
        }
    }
}

/** A pipe table: header row on a tinted band, columns sized to content, scrolls sideways when wide. */
@Composable
private fun MdTable(
    t: MdBlock.Table,
    codeBg: Color,
    link: Color,
) {
    val cell = androidx.compose.ui.Modifier.widthIn(min = 64.dp, max = 220.dp).padding(horizontal = dev.clavent.ui.theme.Space.md, vertical = dev.clavent.ui.theme.Space.sm)
    Column(
        Modifier.fillMaxWidth().clip(Radius.md).hairline(Radius.md, Cp.colors.border).horizontalScroll(rememberScrollState()),
    ) {
        androidx.compose.foundation.layout.Row(Modifier.background(Cp.colors.bgLayer1).height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
            t.header.forEach { h ->
                Text(Markdown.inline(h, codeBg, link), cell, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = Cp.colors.labelPrimary)
            }
        }
        t.rows.forEachIndexed { r, row ->
            if (r > 0) androidx.compose.material3.HorizontalDivider(color = Cp.colors.border)
            androidx.compose.foundation.layout.Row {
                row.forEach { c ->
                    Text(Markdown.inline(c, codeBg, link), cell, style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelPrimary)
                }
            }
        }
    }
}
