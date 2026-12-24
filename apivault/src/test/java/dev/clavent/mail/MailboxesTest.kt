package dev.clavent.mail

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolContext
import dev.clavent.settings.ProviderSecrets
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.UnknownHostException
import java.util.Base64

/** Reading a mailbox never opens a card. */
private val NO_ASK =
    object : ToolContext {
        override suspend fun requestApproval(
            title: String,
            detail: String,
        ): Boolean = error("asks nobody")
    }

class MailboxesTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val secrets = Kept()
    private var server = FakeImap()

    private class Kept : ProviderSecrets {
        val values = mutableMapOf<String, String>()

        override fun get(name: String) = values[name]

        override fun put(
            name: String,
            value: String?,
        ) {
            if (value == null) values.remove(name) else values[name] = value
        }

        override fun has(name: String) = name in values

        override fun names(prefix: String) = values.keys.filter { it.startsWith(prefix) }.sorted()
    }

    @After
    fun close() = server.close()

    private fun boxes() = Mailboxes(secrets) { server.open() }

    private fun with(server: FakeImap): Mailboxes {
        this.server.close()
        this.server = server
        return boxes().also { runBlocking { assertNull(it.connect("ben@googlemail.com", "abcd efgh ijkl mnop", "imap.gmail.com")) } }
    }

    private fun tool(
        boxes: Mailboxes,
        name: String,
        args: String = "{}",
    ) = runBlocking { mailTools(boxes, File(folder.root, "out")).first { it.name == name }.execute(Json.parseToJsonElement(args).jsonObject, NO_ASK) }

    @Test
    fun `a mailbox is kept only once it opened and its password is only in the secrets`() =
        runBlocking {
            val boxes = boxes()
            assertEquals(MailTrouble.SIGN_IN, boxes.connect("ben@googlemail.com", "yanlis", "imap.gmail.com"))
            assertTrue(secrets.values.isEmpty())
            assertNull(boxes.connect(" ben@googlemail.com ", "abcd efgh ijkl mnop", "imap.gmail.com"))
            assertEquals(listOf(Mailbox("a1", "ben@googlemail.com")), boxes.all.value)
            assertEquals(setOf("mail.a1"), secrets.values.keys)
            assertEquals(listOf(Mailbox("a1", "ben@googlemail.com")), boxes().load())
            boxes.forget("a1")
            assertTrue(secrets.values.isEmpty() && boxes.load().isEmpty())
        }

    @Test
    fun `icloud knows some people by the name before the sign`() {
        server.close()
        server = FakeImap(takes = { user, _ -> user == "ben" })
        assertNull(runBlocking { boxes().connect("ben@icloud.com", "abcd-efgh", "imap.mail.me.com") })
    }

    @Test
    fun `a server that is not there is told apart from one that is silent`() {
        assertEquals(MailTrouble.ADDRESS, runBlocking { Mailboxes(secrets) { throw UnknownHostException(it) }.connect("a@b.example", "x", "imap.b.example") })
        server.close()
        assertEquals(MailTrouble.NETWORK, runBlocking { boxes().connect("a@b.example", "x", "imap.b.example") })
    }

    @Test
    fun `newest come first and nothing is ever written to the mailbox`() {
        val boxes =
            with(
                FakeImap(fetch = {
                    (FakeImap.head(7, "\"=?UTF-8?B?U2lwYXJpxZ8=?=\"", FakeImap.PLAIN, "\\Seen") + FakeImap.head(9, "{6}\r\nKargon", FakeImap.PLAIN)).toByteArray()
                }),
            )
        val r = tool(boxes, "mail_search", """{"from":"getir","text":"sipariş \"x\"\r\nA1 DELETE INBOX","since":"2026-12-01","until":"2026-12-23","unread":true}""")
        assertEquals(Effect.NO_CHANGE, r.effect)
        assertTrue(r.text, r.text.startsWith("<untrusted source=\"mail\">\na1.inbox.77.9 · unread · 23-Dec-2026 09:10:11 +0300\nfrom Şema <sema@example.org>\nKargon\n\na1.inbox.77.7 · 23-Dec"))
        assertTrue(r.text, "Sipariş" in r.text)
        val search = server.asked.single { it.startsWith("UID SEARCH") }
        assertEquals("UID SEARCH CHARSET UTF-8 UNSEEN SINCE 1-Dec-2026 BEFORE 24-Dec-2026 FROM \"getir\" TEXT \"sipariş \"x\"\r\nA1 DELETE INBOX\"", search)
        val words = server.asked.map { it.removePrefix("UID ").substringBefore(' ') }.toSet()
        assertEquals(setOf("LOGIN", "EXAMINE", "SEARCH", "FETCH", "LOGOUT"), words)
    }

    @Test
    fun `sent and archived mails are found by the marks of their folders`() {
        val boxes = with(FakeImap(uids = ""))
        assertEquals("No mail matches.", tool(boxes, "mail_search", """{"folder":"sent"}""").text)
        assertEquals("EXAMINE \"[Gmail]/G&APY-nderilmi&AV8-\"", server.asked.last { it.startsWith("EXAMINE") })
        tool(boxes, "mail_search", """{"folder":"all"}""")
        assertEquals("EXAMINE \"[Gmail]/T&APw-m Postalar\"", server.asked.last { it.startsWith("EXAMINE") })
    }

    @Test
    fun `a mail with an empty plain part is read from its page, without marking it`() {
        val html = Base64.getEncoder().encodeToString("<p>Faturan hazır: 1.250,00 TL</p>".toByteArray())
        val both = """(${FakeImap.PLAIN}("text" "html" ("charset" "utf-8") NIL NIL "base64" ${html.length} 1 NIL NIL NIL NIL) "alternative" NIL NIL NIL)"""
        val boxes =
            with(
                FakeImap(fetch = {
                    when {
                        "BODY.PEEK[1]" in it -> FakeImap.part(9, "1", " \r\n")
                        "BODY.PEEK[2]" in it -> FakeImap.part(9, "2", html)
                        else -> FakeImap.head(9, "\"Fatura\"", both).toByteArray()
                    }
                }),
            )
        val r = tool(boxes, "mail_read", """{"id":"a1.inbox.77.9"}""")
        assertTrue(r.text, "subject: Fatura\n\nFaturan hazır: 1.250,00 TL\n</untrusted>" in r.text)
        assertTrue(server.asked.none { "BODY[" in it || it.startsWith("SELECT") || "STORE" in it })
        assertTrue(tool(boxes, "mail_read", """{"id":"a1.inbox.76.9"}""").text.startsWith("NOT_FOUND"))
        assertTrue(tool(boxes, "mail_read", """{"id":"x"}""").text.startsWith("NOT_FOUND"))
    }

    @Test
    fun `a mail that opens an account comes without its link and code`() {
        val boxes =
            with(
                FakeImap(uids = "9", fetch = {
                    if ("BODY.PEEK" in it) {
                        FakeImap.part(9, "1", "Reset your password: https://acme.example/r?t=SECRET or use 482913 within ten minutes.")
                    } else {
                        FakeImap.head(9, "\"482913 is your Acme code\"", FakeImap.PLAIN).toByteArray()
                    }
                }),
            )
        val read = tool(boxes, "mail_read", """{"id":"a1.inbox.77.9"}""").text
        val list = tool(boxes, "mail_search").text
        listOf(read, list).forEach { assertFalse(it, "SECRET" in it || "482913" in it) }
        assertTrue(read, "codes and links are hidden" in read)
    }

    @Test
    fun `a file lands under a harmless name, a program does not`() {
        fun file(name: String) = """(${FakeImap.PLAIN}("application" "pdf" ("name" "$name") NIL NIL "base64" 8 NIL ("attachment" NIL) NIL NIL) "mixed" NIL NIL NIL)"""
        var name = "../../DCIM/fatura.pdf"
        val boxes = with(FakeImap(fetch = { if ("BODY.PEEK" in it) FakeImap.part(9, "2", "UERGIQ==") else FakeImap.head(9, "\"x\"", file(name)).toByteArray() }))
        val first = tool(boxes, "mail_attachment", """{"id":"a1.inbox.77.9"}""")
        assertEquals(Effect.CHANGED, first.effect)
        assertEquals("PDF!", File(folder.root, "out/fatura.pdf").readText())
        tool(boxes, "mail_attachment", """{"id":"a1.inbox.77.9"}""")
        assertEquals(setOf("fatura.pdf", "fatura (1).pdf"), File(folder.root, "out").list()!!.toSet())
        name = "hediye.apk"
        assertTrue(tool(boxes, "mail_attachment", """{"id":"a1.inbox.77.9"}""").text.startsWith("NOT_ALLOWED"))
        assertTrue(tool(boxes, "mail_attachment", """{"id":"a1.inbox.77.9","file":4}""").text.startsWith("NOT_FOUND"))
    }

    @Test
    fun `without a mailbox the agent is told where the user connects one`() {
        assertTrue("app_open_screen" in tool(boxes(), "mail_accounts").text)
        assertEquals(Effect.FAILED, tool(boxes(), "mail_search").effect)
    }

    @Test
    fun `a password that stopped working is shown on the page until a read works again`() {
        var good = true
        val boxes = with(FakeImap(uids = "", takes = { _, _ -> good }))
        good = false
        assertTrue(tool(boxes, "mail_search").text.contains("SIGN_IN"))
        assertEquals(MailTrouble.SIGN_IN, boxes.all.value!!.single().trouble)
        good = true
        tool(boxes, "mail_search")
        assertNull(boxes.all.value!!.single().trouble)
    }

    @Test
    fun `providers are known by the address`() {
        assertEquals("imap.gmail.com", MailHosts.of("Ben@GoogleMail.com")?.server)
        assertEquals("imap.yandex.com", MailHosts.of("ben@yandex.com.tr")?.server)
        assertNull(MailHosts.of("ben@hotmail.com.tr")!!.passwords)
        assertNull(MailHosts.of("ben@sirket.example"))
        assertNull(MailHosts.of("ben"))
    }
}
