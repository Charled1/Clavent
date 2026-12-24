package dev.clavent.tools.contacts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0041: finding a contact by name. */
class ContactMatchTest {
    private fun row(
        name: String,
        number: String,
        type: String? = null,
    ) = PhoneRow(name, number, type)

    @Test fun `case, dotted i and accents do not matter`() {
        val rows = listOf(row("İsmail Şükrü", "1"), row("Işıl Çağ", "2"))
        assertEquals(listOf("İsmail Şükrü"), findContacts(rows, "ismail sukru").map { it.name })
        assertEquals(listOf("Işıl Çağ"), findContacts(rows, "ISIL").map { it.name })
        assertEquals(listOf("Işıl Çağ"), findContacts(rows, "cag").map { it.name })
    }

    @Test fun `every query word must start a word of the name`() {
        val rows = listOf(row("Annem", "1"), row("Ahmet Yılmaz", "2"), row("Mehmet", "3"))
        assertEquals(listOf("Annem"), findContacts(rows, "anne").map { it.name })
        assertEquals(listOf("Ahmet Yılmaz"), findContacts(rows, "ahmet y").map { it.name })
        assertEquals(emptyList<String>(), findContacts(rows, "met").map { it.name })
    }

    @Test fun `an exact name comes first`() {
        val rows = listOf(row("Ali Veli", "1"), row("Ali", "2"), row("Alican", "3"))
        assertEquals("Ali", findContacts(rows, "ali").first().name)
    }

    @Test fun `numbers of one contact are grouped and the same number is not repeated`() {
        val rows = listOf(row("Annem", "+90 555 111 22 33", "mobile"), row("Annem", "0555 111 22 33", "mobile"), row("Annem", "0212 444 55 66", "home"))
        val c = findContacts(rows, "annem").single()
        assertEquals(listOf("+90 555 111 22 33 (mobile)", "0212 444 55 66 (home)"), c.numbers)
    }

    @Test fun `at most five contacts and a blank query finds nothing`() {
        val rows = (1..8).map { row("Ayşe $it", "$it") }
        assertEquals(5, findContacts(rows, "ayşe").size)
        assertEquals(emptyList<Contact>(), findContacts(rows, "  "))
    }

    @Test fun `the result names each contact with its numbers`() {
        val text = formatContacts(listOf(Contact("Annem", listOf("+90 555 111 22 33 (mobile)"))))
        assertTrue(text.contains("Annem: +90 555 111 22 33 (mobile)"))
        assertEquals("No contact matches.", formatContacts(emptyList()))
    }
}
