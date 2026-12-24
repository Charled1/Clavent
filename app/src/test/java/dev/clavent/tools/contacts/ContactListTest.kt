package dev.clavent.tools.contacts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** PLAN 2026-12-04 §2: contact_list pages through the whole address book, alphabetically. */
class ContactListTest {
    private fun row(
        name: String,
        number: String,
    ) = PhoneRow(name, number, null)

    private val rows =
        listOf(row("Zeynep", "1"), row("ahmet", "05551112233"), row("Çağla", "3"), row("Ahmet", "4"), row("Burak", "5"), row("ahmet", "+90 555 111 22 33"))

    @Test fun `names are sorted Turkish-aware and each contact appears once`() {
        val page = listContacts(rows, offset = 0, limit = 10)
        assertEquals(listOf("ahmet", "Ahmet", "Burak", "Çağla", "Zeynep"), page.contacts.map { it.name })
        assertEquals(5, page.total)
    }

    @Test fun `the same number written twice is one number`() {
        assertEquals(listOf("05551112233"), listContacts(rows, 0, 10).contacts.first().numbers)
    }

    @Test fun `offset and limit cut one page`() {
        val page = listContacts(rows, offset = 2, limit = 2)
        assertEquals(listOf("Burak", "Çağla"), page.contacts.map { it.name })
        assertEquals(5, page.total)
    }

    @Test fun `a page past the end is empty and says how many there are`() {
        val page = listContacts(rows, offset = 9, limit = 2)
        assertTrue(page.contacts.isEmpty())
        assertEquals("No contacts from 10 on; the address book has 5.", formatContactPage(page, offset = 9))
    }

    @Test fun `the page line tells where the next page starts`() {
        val text = formatContactPage(listContacts(rows, 0, 2), offset = 0)
        assertEquals("Contacts 1-2 of 5 (next: offset 2)\nahmet: 05551112233\nAhmet: 4", text)
    }

    @Test fun `the last page has no next`() {
        val text = formatContactPage(listContacts(rows, 4, 2), offset = 4)
        assertEquals("Contacts 5-5 of 5\nZeynep: 1", text)
    }
}
