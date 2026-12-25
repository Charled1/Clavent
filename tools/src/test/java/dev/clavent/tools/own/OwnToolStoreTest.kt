package dev.clavent.tools.own

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** ADR-0109: what may be kept as a tool, and that only the user's yes to the text they read puts one into use. */
class OwnToolStoreTest {
    @get:Rule val temp = TemporaryFolder()

    private fun store() = OwnToolStore(File(temp.root, "own-tools")) { 1_000 }

    @Test fun `a proposed tool waits and is not in use until it is approved`() {
        val store = store()
        assertNull(store.propose(ownTool()))
        assertNull(store.find("toplam")?.live)
        val waiting = store.find("toplam")?.waiting
        assertEquals(1, waiting?.version)
        assertEquals(OwnToolStore.Approval.DONE, store.approve("toplam", waiting!!.mark))
        // Read back from the file, as after a restart.
        val again = store().find("toplam")
        assertEquals(waiting.mark, again?.live?.mark)
        assertNull(again?.waiting)
    }

    @Test fun `a yes counts only for the text that was on the screen`() {
        val store = store()
        store.propose(ownTool())
        val read = store.find("toplam")!!.waiting!!.mark
        store.propose(ownTool(code = "async function run() { return { sum: 1 } }"))
        assertEquals(OwnToolStore.Approval.CHANGED, store.approve("toplam", read))
        assertNull(store.find("toplam")?.live)
        assertEquals(OwnToolStore.Approval.MISSING, store.approve("yok", read))
    }

    @Test fun `every part the user reads changes the mark, the date and the trials do not`() {
        val mark = ownTool().mark
        val other = "function check() { return true } // other"
        for (t in listOf(ownTool(code = "function run() {}"), ownTool(check = other), ownTool(may = listOf("budget_add")), ownTool().copy(about = "başka"), ownTool().copy(name = "başka"))) {
            assertNotEquals(mark, t.mark)
        }
        assertEquals(mark, ownTool().copy(version = 4, writtenAt = 9, tries = listOf(OwnTry("a", true))).mark)
    }

    @Test fun `a new version leaves the one in use working and the user can go back`() {
        val store = store()
        store.propose(ownTool())
        store.approve("toplam", ownTool().mark)
        val second = ownTool(code = "async function run() { return { sum: 2 } }")
        store.propose(second)
        assertEquals(1, store.find("toplam")?.live?.version)
        store.approve("toplam", second.mark)
        assertEquals(2, store.find("toplam")?.live?.version)
        assertTrue(store.back("toplam", 1))
        assertEquals(ownTool().mark, store.find("toplam")?.live?.mark)
        assertEquals(listOf(2), store.find("toplam")?.older?.map { it.version })
        assertFalse(store.back("toplam", 7))
    }

    /** Two approved versions, the second in use since [at]. */
    private fun twoVersions(at: LongArray): OwnToolStore {
        val store = OwnToolStore(File(temp.root, "own-tools")) { at[0] }
        for (code in listOf("async function run() { return 1 }", "async function run() { return 2 }")) {
            store.propose(ownTool(code = code))
            store.approve("toplam", store.find("toplam")!!.waiting!!.mark)
        }
        return store
    }

    private fun OwnToolStore.jobs(
        at: LongArray,
        vararg ok: Boolean,
    ) = ok.forEach { record("toplam", OwnRun(++at[0], find("toplam")!!.live!!.version, 5, it)) }

    @Test fun `a version that stops three times in its last ten jobs gives way to the approved one before it`() {
        val at = longArrayOf(1_000)
        val store = twoVersions(at)
        store.jobs(at, false, true, true, false, true)
        assertEquals("two stops are not enough", 2, store.find("toplam")?.live?.version)
        store.jobs(at, false)
        val shelf = store.find("toplam")!!
        assertEquals(1, shelf.live?.version)
        assertEquals(OwnTurn(2, 1, at[0]), shelf.turned)
        assertEquals("the bad one is kept", listOf(2), shelf.older.map { it.version })
        // The older one failing too must not bring the bad one back.
        store.jobs(at, false, false, false)
        assertEquals(1, store.find("toplam")?.live?.version)
        assertTrue(store.find("toplam")!!.stumbles)
    }

    @Test fun `stops long ago are forgotten, and a version the user takes again starts afresh`() {
        val at = longArrayOf(1_000)
        val store = twoVersions(at)
        store.jobs(at, false, false, true, true, true, true, true, true, true, true, true, true, false)
        assertEquals(2, store.find("toplam")?.live?.version)
        store.jobs(at, false, false)
        assertEquals(1, store.find("toplam")?.live?.version)
        at[0]++
        assertTrue(store.back("toplam", 2))
        assertNull("the user decided, the note goes", store.find("toplam")?.turned)
        store.jobs(at, false, false)
        assertEquals("its old stops do not count again", 2, store.find("toplam")?.live?.version)
    }

    @Test fun `a tool without a job for sixty days rests, one job wakes it`() {
        val at = longArrayOf(1_000)
        val store = twoVersions(at)
        val day = 86_400_000L
        assertFalse(store.find("toplam")!!.rests(1_000 + 59 * day))
        assertTrue(store.find("toplam")!!.rests(1_000 + 61 * day))
        at[0] = 1_000 + 61 * day
        store.jobs(at, true)
        assertFalse(store.find("toplam")!!.rests(at[0] + day))
        store.setOn("toplam", false)
        assertFalse("switched off is the user's word, not rest", store.find("toplam")!!.rests(at[0] + 90 * day))
    }

    @Test fun `what the user refused is not brought again, a changed text is`() {
        val store = store()
        store.propose(ownTool())
        store.turnDown("toplam")
        assertNull(store.find("toplam")?.shown)
        assertNotNull(store.propose(ownTool()))
        assertNull(store.propose(ownTool(code = "async function run() { return { sum: 3 } }")))
    }

    @Test fun `the tools of the app are offered once, also after a removal`() {
        val store = store()
        store.offer(listOf(ownTool()))
        assertNotNull(store.find("toplam")?.waiting)
        store.remove("toplam")
        store().offer(listOf(ownTool()))
        assertNull(store().find("toplam"))
    }

    @Test fun `only so many wait at once and only the last jobs are kept`() {
        val store = store()
        repeat(5) { assertNull(store.propose(ownTool().copy(id = "alet-$it"))) }
        assertNotNull(store.propose(ownTool()))
        store.approve("alet-0", store.find("alet-0")!!.waiting!!.mark)
        repeat(60) { store.record("alet-0", OwnRun(it.toLong(), 1, 5, true)) }
        assertEquals(40, store.find("alet-0")?.runs?.size)
        assertEquals(59L, store.find("alet-0")?.runs?.last()?.at)
    }

    @Test fun `a tool reaches only the listed phone tools`() {
        assertNull(OwnToolRules.problem(ownTool()))
        for (closed in listOf("sms_send", "message_send", "shell_exec", "futures_order_propose", "file_delete", "app_open", "settings_set", "own_tool_call", "own_tool_propose", "budget_delete")) {
            val problem = OwnToolRules.problem(ownTool(code = "async function run(i, phone) { phone.write('$closed') }", may = listOf(closed)))
            assertTrue("$closed: $problem", problem.orEmpty().contains("is closed to a tool of your own"))
        }
    }

    @Test fun `a way out is never next to the user's own data`() {
        val code = "async function run(i, phone) { await phone.read('sms_read'); await phone.read('site_api_call') }"
        assertTrue(OwnToolRules.problem(ownTool(code = code, may = listOf("sms_read", "site_api_call"))).orEmpty().contains("carry that data out"))
        assertNull(OwnToolRules.problem(ownTool(code = "async function run(i, phone) { return phone.read('site_api_call') }", may = listOf("site_api_call"))))
        assertTrue((OwnToolRules.READS - OwnToolRules.PRIVATE_READS).none { it.startsWith("health") || it.startsWith("budget") || it.startsWith("notif") })
    }

    @Test fun `a tool without a check, with an unused right or a strange name is refused`() {
        for (bad in listOf(
            ownTool(check = "true"),
            ownTool(code = "let x"),
            ownTool(may = listOf("calendar_add")),
            ownTool().copy(id = "../x"),
            ownTool().copy(id = "Büyük"),
            ownTool().copy(name = "a\nb"),
            ownTool(code = "run" + " ".repeat(OwnToolRules.MAX_CODE)),
        )) {
            assertNotNull(bad.toString().take(80), OwnToolRules.problem(bad))
        }
    }
}

internal fun ownTool(
    code: String = "async function run(input) { return { sum: input.a + input.b } }",
    check: String = "function check(input, output) { return output.sum - input.a === input.b }",
    may: List<String> = emptyList(),
) = OwnTool("toplam", "Toplam", "İki sayıyı toplar.", listOf(OwnInput("a", "first", "number"), OwnInput("b", "second", "number")), may, code, check)
