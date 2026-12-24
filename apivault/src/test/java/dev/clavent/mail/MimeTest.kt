package dev.clavent.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MimeTest {
    @Test
    fun `a letter cut between two encoded words comes whole`() {
        // "ş" is C5 9F: the first word ends with its first half.
        assertEquals("Sipariş geldi", Mime.words("=?UTF-8?Q?Sipari=C5?= =?utf-8?Q?=9F_geldi?="))
        assertEquals("Re: Şema burada", Mime.words("Re: =?UTF-8?B?xZ5lbWE=?= burada"))
        assertEquals("ığş", Mime.words("=?iso-8859-9?Q?=FD=F0=FE?="))
        assertEquals("2 =? 3", Mime.words("2 =? 3"))
    }

    @Test
    fun `quoted text loses its soft breaks and a cut end does not break it`() {
        assertEquals("çok uzun = satır", String(Mime.decode("=C3=A7ok =\r\nuzun =3D sat=C4=B1r".toByteArray(), "quoted-printable")))
        assertEquals("ab=", String(Mime.decode("ab=".toByteArray(), "quoted-printable")))
        assertEquals("Merhab", String(Mime.decode("TWVy\r\naGFiYQ".dropLast(1).toByteArray(), "base64")).take(6))
        assertEquals("Mer", String(Mime.decode("TWVya".toByteArray(), "base64")))
    }

    @Test
    fun `a page of mail becomes its words with the links behind them`() {
        val page =
            "<html><head><style>p{x:1}</style><title>t</title></head><body><!-- gizli --><p>Merhaba&nbsp;&#199;a&#x11F;lar,</p><table><tr><td>Toplam</td><td>1.250,00&nbsp;&euro;</td></tr></table>" +
                "<a class=x href=\"https://example.org/f?a=1&amp;b=2\">Faturay\u0131 a\u00e7</a><br>Son</body></html>"
        assertEquals("Merhaba Çağlar,\nToplam 1.250,00 €\n\nFaturayı aç (https://example.org/f?a=1&b=2)\nSon", Mime.plain(page))
    }

    @Test
    fun `parts carry the numbers the server knows them by`() {
        val text =
            """((("text" "plain" ("charset" "iso-8859-9") NIL NIL "quoted-printable" 90 3 NIL NIL NIL NIL)("text" "html" ("charset" "utf-8") NIL NIL "base64" 400 9 NIL NIL NIL NIL) "alternative" ("boundary" "b") NIL NIL)""" +
                """("application" "pdf" ("name" "=?UTF-8?Q?Fatura_=C5=9Eubat.pdf?=") NIL NIL "base64" 4000 NIL ("attachment" NIL) NIL NIL)""" +
                """("application" "octet-stream" NIL NIL NIL "base64" 40 NIL ("attachment" ("filename*0*" "utf-8''%C3%B6zet" "filename*1*" "%20son.xlsx")) NIL NIL) "mixed" ("boundary" "a") NIL NIL)"""
        val parts = Mime.parts(ImapReader("* 1 X $text\r\n".byteInputStream()).reply().items.single())
        assertEquals(listOf("1.1", "1.2", "2", "3"), parts.map { it.number })
        assertEquals(listOf("", "", "Fatura Şubat.pdf", "özet son.xlsx"), parts.map { it.name })
        assertEquals("iso-8859-9", parts[0].charset)
        assertEquals(3000, parts[2].bytes)
    }

    @Test
    fun `mails that open an account are known in both languages`() {
        listOf(
            "Şifreni sıfırla",
            "ŞİFRENİZİ YENİLEYİN: şifre sıfırlama bağlantısı",
            "Instagram: 482913 doğrulama kodunuz",
            "Your verification code",
            "Reset your password",
            "Verify your email address",
            "GİRİŞ KODU",
            "Tek kullanımlık parola",
            "Your Acme code is 93810",
            "Confirm your new account",
        ).forEach { assertTrue(it, MailGuard.signIn(it)) }
        listOf("Siparişin yola çıktı", "Aralık 2026 faturanız", "Toplantı yarın 14:30", "Your receipt from the shop", "Hesap özetiniz hazır").forEach { assertFalse(it, MailGuard.signIn(it)) }
    }

    @Test
    fun `codes and links go, amounts and times stay`() {
        assertEquals("Kodun [code hidden], ya da [code hidden]. [link hidden]", MailGuard.hide("Kodun 482913, ya da 482-913. https://a.example/reset?t=abc"))
        assertEquals("[code hidden] ile gir", MailGuard.hide("G4KQ-72ZP ile gir"))
        assertEquals("saat 14:30, 1.250,00 TL, 23.12.2026", MailGuard.hide("saat 14:30, 1.250,00 TL, 23.12.2026"))
    }
}
