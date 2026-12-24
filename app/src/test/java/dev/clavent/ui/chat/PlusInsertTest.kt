package dev.clavent.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** E1: what the "+" sheet puts into the draft (spec 2026-11-28-composer-plus-sheet-design). */
class PlusInsertTest {
    @Test
    fun `append to a blank draft is the block alone`() {
        assertEquals("> a", PlusInsert.append("  \n", "> a"))
    }

    @Test
    fun `append to a draft leaves one blank line between`() {
        assertEquals("hello\n\n> a", PlusInsert.append("hello\n\n\n", "> a"))
    }

    @Test
    fun `quote marks every line and puts the title first`() {
        assertEquals("> Shop\n> milk\n> eggs", PlusInsert.quote("Shop", "milk\neggs"))
        assertEquals("> milk", PlusInsert.quote(null, "milk"))
        assertEquals("> milk", PlusInsert.quote(" ", "milk"))
    }

    @Test
    fun `a long quote is cut with an ellipsis`() {
        val q = PlusInsert.quote(null, "x".repeat(2500))
        assertEquals("> " + "x".repeat(2000) + "…", q)
    }

    @Test
    fun `open items keep unchecked texts only`() {
        val content = "- [ ] milk\n- [x] bread\n* [ ] eggs\nnote\n- [X] tea\n  - [ ]  jam "
        assertEquals(listOf("milk", "eggs", "jam"), PlusInsert.openItems(content))
    }

    @Test
    fun `a list block quotes the open items under the title`() {
        assertEquals("> Shop\n> - [ ] milk\n> - [ ] eggs", PlusInsert.listBlock("Shop", "- [ ] milk\n- [x] bread\n- [ ] eggs"))
    }

    @Test
    fun `a list with nothing open gives no block`() {
        assertNull(PlusInsert.listBlock("Shop", "- [x] bread\nnote"))
    }

    @Test
    fun `the skill prefix goes first and is never doubled`() {
        val p = "Use the \"pdf\" skill: "
        val once = PlusInsert.withSkill("  read this", p)
        assertEquals("Use the \"pdf\" skill: read this", once)
        assertEquals(once, PlusInsert.withSkill(once, p))
        assertEquals(p, PlusInsert.withSkill("", p))
    }

    @Test
    fun `clipboard kind`() {
        assertEquals(ClipKind.ATTACH, PlusInsert.clip(true, "x"))
        assertEquals(ClipKind.TEXT, PlusInsert.clip(false, "x"))
        assertEquals(ClipKind.EMPTY, PlusInsert.clip(false, "  "))
        assertEquals(ClipKind.EMPTY, PlusInsert.clip(false, null))
    }
}
