package dev.clavent.automation

/** A connector file problem with its line (ADR-0004: the user previews and test-runs before saving). */
class ConnectorParseException(
    message: String,
    val line: Int = 0,
) : Exception(if (line > 0) "line $line: $message" else message)

/** The YAML subset a connector may use: block maps/sequences, flow maps/lists, quoted or plain scalars. */
sealed interface YamlValue {
    data class Scalar(val text: String) : YamlValue

    data class Map(val entries: LinkedHashMap<String, YamlValue>) : YamlValue

    data class List(val items: kotlin.collections.List<YamlValue>) : YamlValue
}

/**
 * Hand-rolled parser for the connector subset of YAML (ADR-0004): no new dependency, and the
 * grammar stays exactly as wide as connector files need. Anything outside the subset is a parse
 * error with its line, never a silent misread.
 */
object ConnectorYaml {
    fun parse(text: String): YamlValue {
        val lines = prepare(text)
        if (lines.isEmpty()) throw ConnectorParseException("empty connector file")
        val parser = Parser(lines.toMutableList())
        val value = parser.parseBlock(lines.first().indent)
        if (!parser.atEnd()) throw ConnectorParseException("unexpected content", parser.current().no)
        return value
    }

    private data class Line(
        var indent: Int,
        var text: String,
        val no: Int,
    )

    private fun prepare(text: String): List<Line> {
        val out = mutableListOf<Line>()
        text.lines().forEachIndexed { index, raw ->
            val no = index + 1
            var indent = 0
            while (indent < raw.length && raw[indent] == ' ') indent++
            if (indent < raw.length && raw[indent] == '\t') throw ConnectorParseException("tab indentation is not allowed", no)
            val content = stripComment(raw.substring(indent)).trimEnd()
            if (content.isNotBlank()) out += Line(indent, content, no)
        }
        return out
    }

    /** Cuts a trailing comment that starts outside any quote. */
    private fun stripComment(s: String): String {
        var quote = ' '
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (quote == '"') {
                if (c == '\\') {
                    i++
                } else if (c == '"') {
                    quote = ' '
                }
            } else if (quote == '\'') {
                if (c == '\'') quote = ' '
            } else if (c == '"' || c == '\'') {
                quote = c
            } else if (c == '#' && (i == 0 || s[i - 1] == ' ')) {
                return s.substring(0, i)
            }
            i++
        }
        return s
    }

    private class Parser(
        private val lines: MutableList<Line>,
    ) {
        private var pos = 0

        fun atEnd(): Boolean = pos >= lines.size

        fun current(): Line = lines[pos]

        fun parseBlock(minIndent: Int): YamlValue {
            if (atEnd() || current().indent < minIndent) return YamlValue.Scalar("")
            val line = current()
            return when {
                isSeqItem(line.text) -> parseSequence(line.indent)
                mappingColon(line.text) >= 0 -> parseMapping(line.indent)
                else -> {
                    pos++
                    YamlValue.Scalar(parseScalarToken(line.text, line.no))
                }
            }
        }

        private fun isSeqItem(text: String): Boolean = text == "-" || text.startsWith("- ")

        private fun parseMapping(indent: Int): YamlValue.Map {
            val entries = LinkedHashMap<String, YamlValue>()
            while (!atEnd() && current().indent == indent && mappingColon(current().text) >= 0) {
                val line = current()
                val colon = mappingColon(line.text)
                val key = parseScalarToken(line.text.substring(0, colon).trim(), line.no)
                if (key.isBlank()) throw ConnectorParseException("empty key", line.no)
                if (entries.containsKey(key)) throw ConnectorParseException("duplicate key '$key'", line.no)
                val rest = line.text.substring(colon + 1).trim()
                pos++
                val value =
                    when {
                        rest.isNotEmpty() -> parseInline(rest, line.no)
                        atEnd() || current().indent < indent -> YamlValue.Scalar("")
                        current().indent > indent -> parseBlock(current().indent)
                        current().indent == indent && isSeqItem(current().text) -> parseSequence(indent)
                        else -> YamlValue.Scalar("")
                    }
                entries[key] = value
            }
            return YamlValue.Map(entries)
        }

        private fun parseSequence(indent: Int): YamlValue.List {
            val items = mutableListOf<YamlValue>()
            while (!atEnd() && current().indent == indent && isSeqItem(current().text)) {
                val line = current()
                val content = line.text.substring(1).trim()
                if (content.isEmpty()) {
                    pos++
                    items += if (!atEnd() && current().indent > indent) parseBlock(current().indent) else YamlValue.Scalar("")
                } else {
                    // The item's own block starts two columns past the dash; rewrite the line so
                    // continuation keys of a mapping item align under the first key.
                    line.indent += 2
                    line.text = content
                    items += parseBlock(indent + 2)
                }
            }
            return YamlValue.List(items)
        }

        /** Index of the mapping colon (followed by space or end), outside quotes and flow depth; -1 if none. */
        private fun mappingColon(s: String): Int {
            var quote = ' '
            var depth = 0
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (quote == '"') {
                    if (c == '\\') {
                        i++
                    } else if (c == '"') {
                        quote = ' '
                    }
                } else if (quote == '\'') {
                    if (c == '\'') quote = ' '
                } else {
                    when (c) {
                        '"', '\'' -> quote = c
                        '{', '[' -> depth++
                        '}', ']' -> depth--
                        ':' -> if (depth == 0 && (i == s.length - 1 || s[i + 1] == ' ')) return i
                    }
                }
                i++
            }
            return -1
        }

        private fun parseInline(
            s: String,
            no: Int,
        ): YamlValue {
            val flow = FlowParser(s, no)
            val value = flow.parseValue()
            flow.skipWs()
            if (!flow.atEnd()) throw ConnectorParseException("trailing characters after value", no)
            return value
        }

        private fun parseScalarToken(
            s: String,
            no: Int,
        ): String {
            val t = s.trim()
            if (t.isEmpty()) return ""
            return when (t.first()) {
                '"' -> {
                    val flow = FlowParser(t, no)
                    val value = flow.parseDoubleQuoted()
                    flow.skipWs()
                    if (!flow.atEnd()) throw ConnectorParseException("trailing characters after quoted string", no)
                    value
                }
                '\'' -> {
                    val flow = FlowParser(t, no)
                    val value = flow.parseSingleQuoted()
                    flow.skipWs()
                    if (!flow.atEnd()) throw ConnectorParseException("trailing characters after quoted string", no)
                    value
                }
                else -> t
            }
        }

        private class FlowParser(
            private val s: String,
            private val no: Int,
        ) {
            private var pos = 0

            fun atEnd(): Boolean = pos >= s.length

            fun skipWs() {
                while (pos < s.length && s[pos] == ' ') pos++
            }

            fun parseValue(): YamlValue {
                skipWs()
                if (atEnd()) throw ConnectorParseException("unexpected end of flow value", no)
                return when (s[pos]) {
                    '{' -> parseFlowMap()
                    '[' -> parseFlowList()
                    '"' -> YamlValue.Scalar(parseDoubleQuoted())
                    '\'' -> YamlValue.Scalar(parseSingleQuoted())
                    else -> YamlValue.Scalar(parsePlain())
                }
            }

            private fun parseFlowMap(): YamlValue.Map {
                pos++ // {
                val entries = LinkedHashMap<String, YamlValue>()
                skipWs()
                if (!atEnd() && s[pos] == '}') {
                    pos++
                    return YamlValue.Map(entries)
                }
                while (true) {
                    skipWs()
                    if (atEnd()) throw ConnectorParseException("unterminated flow mapping", no)
                    val key =
                        when (s[pos]) {
                            '"' -> parseDoubleQuoted()
                            '\'' -> parseSingleQuoted()
                            else -> parseFlowKey()
                        }.trim()
                    if (key.isBlank()) throw ConnectorParseException("empty flow-mapping key", no)
                    skipWs()
                    if (atEnd() || s[pos] != ':') throw ConnectorParseException("expected ':' in flow mapping", no)
                    pos++
                    val value = parseValue()
                    if (entries.put(key, value) != null) throw ConnectorParseException("duplicate key '$key'", no)
                    skipWs()
                    if (atEnd()) throw ConnectorParseException("unterminated flow mapping", no)
                    when (s[pos]) {
                        ',' -> pos++
                        '}' -> {
                            pos++
                            return YamlValue.Map(entries)
                        }
                        else -> throw ConnectorParseException("expected ',' or '}' in flow mapping", no)
                    }
                }
            }

            private fun parseFlowList(): YamlValue.List {
                pos++ // [
                val items = mutableListOf<YamlValue>()
                skipWs()
                if (!atEnd() && s[pos] == ']') {
                    pos++
                    return YamlValue.List(items)
                }
                while (true) {
                    items += parseValue()
                    skipWs()
                    if (atEnd()) throw ConnectorParseException("unterminated flow list", no)
                    when (s[pos]) {
                        ',' -> pos++
                        ']' -> {
                            pos++
                            return YamlValue.List(items)
                        }
                        else -> throw ConnectorParseException("expected ',' or ']' in flow list", no)
                    }
                }
            }

            fun parseDoubleQuoted(): String {
                pos++ // opening quote
                val out = StringBuilder()
                while (pos < s.length) {
                    val c = s[pos++]
                    when (c) {
                        '"' -> return out.toString()
                        '\\' -> {
                            if (pos >= s.length) break
                            out.append(
                                when (val e = s[pos++]) {
                                    'n' -> '\n'
                                    't' -> '\t'
                                    'r' -> '\r'
                                    else -> e
                                },
                            )
                        }
                        else -> out.append(c)
                    }
                }
                throw ConnectorParseException("unterminated double-quoted string", no)
            }

            fun parseSingleQuoted(): String {
                pos++ // opening quote
                val out = StringBuilder()
                while (pos < s.length) {
                    val c = s[pos++]
                    if (c == '\'') {
                        if (pos < s.length && s[pos] == '\'') {
                            out.append('\'')
                            pos++
                        } else {
                            return out.toString()
                        }
                    } else {
                        out.append(c)
                    }
                }
                throw ConnectorParseException("unterminated single-quoted string", no)
            }

            private fun parsePlain(): String {
                val start = pos
                while (pos < s.length && s[pos] !in ",}]") pos++
                return s.substring(start, pos).trim()
            }

            /** A flow-mapping key: plain text up to the ':' separator (values may contain ':'). */
            private fun parseFlowKey(): String {
                val start = pos
                while (pos < s.length && s[pos] !in ":,}]") pos++
                return s.substring(start, pos).trim()
            }
        }
    }
}
