package dev.clavent.mail

import dev.clavent.apivault.PublicAddresses
import dev.clavent.settings.ProviderSecrets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.UnknownHostException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** Who keeps the mails of an address, and where its owner makes a password for an app. */
data class MailHost(
    val name: String,
    val server: String,
    /** Null when the provider takes no such password: its mails cannot be read this way. */
    val passwords: String?,
)

object MailHosts {
    private val GMAIL = MailHost("Gmail", "imap.gmail.com", "https://myaccount.google.com/apppasswords")
    private val ICLOUD = MailHost("iCloud", "imap.mail.me.com", "https://account.apple.com/account/manage")
    private val YAHOO = MailHost("Yahoo", "imap.mail.yahoo.com", "https://login.yahoo.com/account/security")
    private val YANDEX = MailHost("Yandex", "imap.yandex.com", "https://id.yandex.com/security/app-passwords")

    /** Takes only its own sign-in window since September 2024. */
    private val OUTLOOK = MailHost("Outlook", "outlook.office365.com", null)

    /** The provider of [address], or null when only its owner knows the server. */
    fun of(address: String): MailHost? {
        val domain = address.substringAfterLast('@', "").trim().lowercase(Locale.ROOT)
        return when {
            domain == "gmail.com" || domain == "googlemail.com" -> GMAIL
            domain in setOf("icloud.com", "me.com", "mac.com") -> ICLOUD
            domain.startsWith("yahoo.") || domain in setOf("ymail.com", "rocketmail.com") -> YAHOO
            domain.startsWith("yandex.") || domain == "ya.ru" -> YANDEX
            Regex("(outlook|hotmail|live|msn)\\.[a-z.]+").matches(domain) -> OUTLOOK
            else -> null
        }
    }
}

/** A mailbox the user connected. The password is not in here. */
data class Mailbox(
    val id: String,
    val address: String,
    /** What went wrong at the last read, or null. */
    val trouble: MailTrouble? = null,
)

enum class MailFolder { INBOX, SENT, ALL }

data class MailQuery(
    val from: String? = null,
    val subject: String? = null,
    val text: String? = null,
    val since: LocalDate? = null,
    val until: LocalDate? = null,
    val unread: Boolean = false,
    val folder: MailFolder = MailFolder.INBOX,
    val limit: Int = 10,
)

data class MailHead(
    val id: String,
    val from: String,
    val to: String,
    val subject: String,
    val date: String,
    val unread: Boolean,
    val files: List<Part>,
)

data class Mail(
    val head: MailHead,
    val text: String,
    /** It opens an account: its links and codes are not in [text]. */
    val signIn: Boolean,
)

class MailFile(
    val name: String,
    val bytes: ByteArray,
)

/** The mailboxes of this phone, read-only (ADR-0116). */
class Mailboxes(
    private val secrets: ProviderSecrets,
    private val open: (server: String) -> Socket = ::secured,
) {
    @Serializable
    private data class Stored(
        val address: String,
        val user: String,
        val server: String,
        val password: String,
    )

    private val boxes = MutableStateFlow<List<Mailbox>?>(null)

    /** Null until [load] ran once: the store is not touched before somebody asks. */
    val all: StateFlow<List<Mailbox>?> = boxes.asStateFlow()

    suspend fun load(): List<Mailbox> = withContext(Dispatchers.IO) { known() }

    /** Tries the mailbox and keeps it only if it opens; null when it did. An address that is there gets the new password. */
    suspend fun connect(
        address: String,
        password: String,
        server: String,
    ): MailTrouble? =
        withContext(Dispatchers.IO) {
            val clean = address.trim()
            // Google shows its password in four groups; the spaces are not part of it.
            val key = if (server.endsWith("gmail.com")) password.filterNot(Char::isWhitespace) else password.trim()
            val names = listOf(clean, clean.substringBefore('@')).take(if (server in BY_NAME) 2 else 1)
            var why: MailTrouble? = null
            val stored =
                names.map { Stored(clean, it, server.trim(), key) }.firstOrNull {
                        s ->
                    runCatching { trying { session(s) { it.examine(INBOX) } } }.onFailure { why = (it as? MailException)?.why ?: throw it }.isSuccess
                }
            if (stored == null) return@withContext why
            val now = known()
            val id = now.firstOrNull { it.address.equals(clean, ignoreCase = true) }?.id ?: (1..MOST).map { "a$it" }.first { i -> now.none { it.id == i } }
            secrets.putSync(KEY + id, Json.encodeToString(Stored.serializer(), stored))
            boxes.value = (now.filterNot { it.id == id } + Mailbox(id, clean)).sortedBy { it.id }
            null
        }

    suspend fun forget(id: String) =
        withContext(Dispatchers.IO) {
            secrets.putSync(KEY + id, null)
            boxes.value = known().filterNot { it.id == id }
        }

    /** Newest first. */
    suspend fun search(
        id: String,
        query: MailQuery,
    ): List<MailHead> =
        reading(id) { s ->
            val validity = s.examine(folder(s, query.folder))
            val found = s.search(criteria(query)).takeLast(query.limit).asReversed()
            val heads = s.heads(found).associateBy { it["UID"].text()?.toLongOrNull() }
            found.mapNotNull { uid -> heads[uid]?.let { head(it, "$id.${query.folder.name.lowercase()}.$validity.$uid") } }
        }

    suspend fun read(mail: String): Mail =
        at(mail) { s, uid ->
            val raw = s.heads(listOf(uid)).firstOrNull() ?: throw MailException(MailTrouble.GONE)
            val head = head(raw, mail)
            val texts = Mime.parts(raw["BODYSTRUCTURE"]).filter { it.name.isEmpty() && it.type.startsWith("text/") }

            fun shown(part: Part): String {
                val said = String(Mime.decode(s.part(uid, part.number, TEXT), part.encoding), Mime.charset(part.charset))
                return if (part.type == "text/html") Mime.plain(said) else Mime.tidy(said)
            }
            // Many senders leave the plain part empty or a mere "open this in a browser".
            val plain = texts.firstOrNull { it.type == "text/plain" }?.let(::shown).orEmpty()
            val text = if (plain.length >= ENOUGH) plain else texts.firstOrNull { it.type == "text/html" }?.let(::shown)?.ifBlank { null } ?: plain
            val signIn = MailGuard.signIn(head.subject) || MailGuard.signIn(text)
            Mail(if (signIn) head.copy(subject = MailGuard.hide(head.subject)) else head, if (signIn) MailGuard.hide(text) else text, signIn)
        }

    /** The [number]th file of a mail, counted from 1. */
    suspend fun file(
        mail: String,
        number: Int,
    ): MailFile =
        at(mail) { s, uid ->
            val raw = s.heads(listOf(uid)).firstOrNull() ?: throw MailException(MailTrouble.GONE)
            val part = head(raw, mail).files.getOrNull(number - 1) ?: throw MailException(MailTrouble.GONE)
            if (part.bytes > FILE) throw MailException(MailTrouble.TOO_BIG)
            MailFile(part.name, Mime.decode(s.part(uid, part.number, part.size), part.encoding))
        }

    private fun head(
        raw: Map<String, Item>,
        id: String,
    ): MailHead {
        val envelope = raw["ENVELOPE"].group()
        val flags = raw["FLAGS"].group().mapNotNull { it.text()?.lowercase() }
        // A mail inside a mail would come around the guard as a file.
        val files = Mime.parts(raw["BODYSTRUCTURE"]).filter { it.name.isNotEmpty() && !it.type.startsWith("message/") }
        return MailHead(
            id,
            people(envelope.getOrNull(FROM)),
            people(envelope.getOrNull(TO)),
            Mime.words(envelope.getOrNull(1).text().orEmpty()),
            raw["INTERNALDATE"].text().orEmpty().trim(),
            "\\seen" !in flags,
            files,
        )
    }

    /** The address always stands by the name: a name can say anything. */
    private fun people(item: Item?): String =
        item.group().map { it.group() }.filter { it.size >= 4 && it[3].text() != null }.take(PEOPLE).joinToString(", ") { p ->
            val address = "${p[2].text().orEmpty()}@${p[3].text()}"
            val name = Mime.words(p[0].text().orEmpty())
            if (name.isBlank() || name == address) address else "$name <$address>"
        }

    private fun criteria(q: MailQuery): List<Any> {
        val said = listOfNotNull(q.from?.let { "FROM" to it }, q.subject?.let { "SUBJECT" to it }, q.text?.let { "TEXT" to it })
        return buildList {
            if (said.any { (_, v) -> v.any { it.code > ASCII } }) add("CHARSET UTF-8 ")
            add(if (q.unread) "UNSEEN" else "ALL")
            q.since?.let { add(" SINCE ${DAY.format(it)}") }
            q.until?.let { add(" BEFORE ${DAY.format(it.plusDays(1))}") }
            said.forEach { (k, v) ->
                add(" $k ")
                add(ImapSession.Said(v))
            }
        }
    }

    private fun folder(
        s: ImapSession,
        which: MailFolder,
    ): String {
        if (which == MailFolder.INBOX) return INBOX
        val mark = if (which == MailFolder.SENT) "\\sent" else "\\all"
        return s.folders().firstOrNull { mark in it.marks }?.name ?: if (which == MailFolder.ALL) INBOX else throw MailException(MailTrouble.GONE)
    }

    private suspend fun <T> at(
        mail: String,
        use: (ImapSession, Long) -> T,
    ): T {
        val (id, folder, validity, uid) = mail.split('.').takeIf { it.size == 4 } ?: throw MailException(MailTrouble.GONE)
        val which = MailFolder.entries.firstOrNull { it.name.equals(folder, ignoreCase = true) } ?: throw MailException(MailTrouble.GONE)
        val number = uid.toLongOrNull() ?: throw MailException(MailTrouble.GONE)
        return reading(id) { s ->
            if (s.examine(folder(s, which)).toString() != validity) throw MailException(MailTrouble.GONE)
            use(s, number)
        }
    }

    private suspend fun <T> reading(
        id: String,
        use: (ImapSession) -> T,
    ): T =
        withContext(Dispatchers.IO) {
            val stored = stored(id) ?: throw MailException(MailTrouble.GONE)
            var trouble: MailTrouble? = null
            try {
                trying { session(stored, use) }
            } catch (e: MailException) {
                // Only what the next read would meet as well is worth telling on the page.
                trouble = e.why.takeIf { it == MailTrouble.SIGN_IN || it == MailTrouble.ADDRESS || it == MailTrouble.NETWORK }
                throw e
            } finally {
                boxes.value = known().map { if (it.id == id) it.copy(trouble = trouble) else it }
            }
        }

    private fun <T> session(
        stored: Stored,
        use: (ImapSession) -> T,
    ): T =
        ImapSession(open(stored.server)).use {
            it.login(stored.user, stored.password)
            use(it)
        }

    private fun <T> trying(use: () -> T): T =
        try {
            use()
        } catch (e: MailException) {
            throw e
        } catch (e: UnknownHostException) {
            throw MailException(MailTrouble.ADDRESS, e)
        } catch (e: IOException) {
            throw MailException(MailTrouble.NETWORK, e)
        }

    private fun known(): List<Mailbox> = boxes.value ?: secrets.names(KEY).mapNotNull { n -> stored(n.removePrefix(KEY))?.let { Mailbox(n.removePrefix(KEY), it.address) } }.also { boxes.value = it }

    private fun stored(id: String): Stored? = secrets.get(KEY + id)?.let { runCatching { Json.decodeFromString(Stored.serializer(), it) }.getOrNull() }

    companion object {
        const val MOST = 3
        const val FILE = 20_000_000L

        /** They know most people by what stands before the @. */
        private val BY_NAME = setOf("imap.mail.me.com", "imap.yandex.com")
        private const val KEY = "mail."
        private const val INBOX = "INBOX"
        private const val TEXT = 400_000L
        private const val ENOUGH = 40
        private const val PEOPLE = 5
        private const val FROM = 2
        private const val TO = 5
        private const val ASCII = 126
        private const val PORT = 993
        private const val CONNECT_MS = 10_000
        private const val READ_MS = 25_000
        private val DAY = DateTimeFormatter.ofPattern("d-MMM-yyyy", Locale.ENGLISH)

        /** Only over TLS, only to the server the certificate names, only on the public internet. */
        private fun secured(server: String): Socket {
            val addresses = InetAddress.getAllByName(server)
            if (addresses.isEmpty() || addresses.any { !PublicAddresses.isPublic(it) }) throw MailException(MailTrouble.ADDRESS)
            val plain = Socket()
            try {
                plain.connect(InetSocketAddress(addresses.first(), PORT), CONNECT_MS)
                plain.soTimeout = READ_MS
                val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(plain, server, PORT, true) as SSLSocket
                tls.sslParameters = tls.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                tls.startHandshake()
                return tls
            } catch (e: IOException) {
                plain.close()
                throw e
            }
        }
    }
}
