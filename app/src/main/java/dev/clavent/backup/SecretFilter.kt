package dev.clavent.backup

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import java.io.File
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.ParserConfigurationException
import javax.xml.transform.TransformerException
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

/**
 * What must never enter a backup (ADR-0062): the whole `secrets` prefs file, and any preference
 * whose key name, split into segments, contains a secret word (`api_key`, `authToken`, `lockPin`…).
 * Segmentation keeps innocent names (`monkey`, `keyboardLayout`) out of the denylist.
 */
object SecretNames {
    const val SECRETS_PREFS = "secrets"

    private val SECRET_SEGMENTS =
        setOf("key", "secret", "token", "password", "passwd", "pw", "pin", "credential", "credentials", "apikey")

    fun isExcludedPrefs(name: String): Boolean = name == SECRETS_PREFS

    fun isSecretKeyName(name: String): Boolean = segments(name).any { it in SECRET_SEGMENTS }

    private fun segments(name: String): List<String> =
        name.split(Regex("[^A-Za-z0-9]+")).filter { it.isNotEmpty() }.flatMap { camelSplit(it) }

    private fun camelSplit(chunk: String): List<String> {
        val out = mutableListOf<String>()
        val current = StringBuilder()
        chunk.forEachIndexed { index, ch ->
            val boundary =
                index > 0 && ch.isUpperCase() && (chunk[index - 1].isLowerCase() || chunk[index - 1].isDigit())
            if (boundary && current.isNotEmpty()) {
                out += current.toString().lowercase()
                current.clear()
            }
            current.append(ch)
        }
        if (current.isNotEmpty()) out += current.toString().lowercase()
        return out
    }
}

/**
 * Copies a SharedPreferences XML file without its secret-named entries.
 * Defense in depth: applied on create and again on restore.
 */
object PrefsFilter {
    fun filter(
        input: File,
        output: File,
    ) = filter(input, output, DocumentBuilderFactory::newInstance)

    /** [factories] is injectable so tests can stand in for Android's parser, which rejects some JAXP setters. */
    internal fun filter(
        input: File,
        output: File,
        factories: () -> DocumentBuilderFactory,
    ) {
        val document = parse(input, factories())
        dropSecretEntries(document)
        write(document, output)
    }

    private fun parse(
        input: File,
        factory: DocumentBuilderFactory,
    ): Document {
        // Android's parser throws UnsupportedOperationException on setXIncludeAware (device crash 2026-12-12),
        // so each hardening call is best effort; the entity resolver below blocks external entities either way.
        runCatching { factory.isXIncludeAware = false }
        runCatching { factory.isExpandEntityReferences = false }
        val builder =
            try {
                factory.newDocumentBuilder()
            } catch (e: ParserConfigurationException) {
                fail(e)
            }
        builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
        return try {
            builder.parse(input)
        } catch (e: SAXException) {
            fail(e)
        }
    }

    private fun dropSecretEntries(document: Document) {
        val root = document.documentElement ?: return
        val drop = mutableListOf<Element>()
        val children = root.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node is Element && SecretNames.isSecretKeyName(node.getAttribute("name"))) drop += node
        }
        drop.forEach { root.removeChild(it) }
    }

    private fun write(
        document: Document,
        output: File,
    ) {
        output.parentFile?.mkdirs()
        val transformer =
            try {
                TransformerFactory.newInstance().newTransformer()
            } catch (e: TransformerException) {
                fail(e)
            }
        try {
            output.outputStream().buffered().use { stream ->
                transformer.transform(DOMSource(document), StreamResult(stream))
            }
        } catch (e: TransformerException) {
            fail(e)
        }
    }

    private fun fail(cause: Throwable): Nothing {
        throw BackupException(BackupFailure.IO, "preferences could not be filtered", cause)
    }
}
