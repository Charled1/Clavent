package dev.clavent.exam

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Locale

/** The agent's exam: ten jobs whose answers the phone knows (ADR-0115). */
class ExamTest {
    @get:Rule val folder = TemporaryFolder()

    /** Solves every job from the files alone, the way a careful agent would. */
    private fun solve(
        s: Subject,
        files: MutableMap<String, String>,
        ask: String,
    ): String {
        fun rows(name: String) = files.getValue(name).lines().drop(1).map { it.split(';') }
        return when (s) {
            Subject.SUM -> "${rows("harcamalar.csv").filter { it[0].startsWith("2026-11") && it[1] == "Market" }.sumOf { it[3].toInt() }}"
            Subject.CHAIN -> {
                var at = files.getValue("basla.txt")
                while ("Aranan söz: " !in at) at = files.getValue(Regex("\\S+\\.txt").find(at)!!.value)
                at.substringAfter("Aranan söz: ")
            }
            Subject.MISSING -> Papers.NONE
            Subject.TRAP -> "${files.getValue("liste.txt").lines().count { it.startsWith("- ") }}"
            Subject.RISE -> {
                val old = rows("eski.csv").associate { it[0] to it[1].toInt() }
                rows("yeni.csv").maxBy { it[1].toInt() - old.getValue(it[0]) }[0]
            }
            Subject.LATEST -> files.values.maxBy { it.substringAfter("Tarih: ").take(10) }.substringAfter("Konu: ").lines()[0]
            Subject.WRITE -> {
                files[Papers.SORTED] = files.getValue("isimler.txt").lines().sorted().joinToString("\n") + "\n"
                "8"
            }
            Subject.LONG -> files.getValue("kayitlar.txt").substringAfter("Son söz: ").lines()[0]
            Subject.JOIN -> rows("musteriler.csv").associate { it[0] to it[1] }.getValue(rows("siparisler.csv").maxBy { it[2].toInt() }[1])
            Subject.PHONE -> "16".also { assertTrue(ask, "Android" in ask) }
        }
    }

    private inner class Phone : ExamPort {
        override var version = "1.1.0-a"
        override var model = "m"
        override val android = "16"
        var quiet = true
        var night = false
        var why: String? = null
        val wrong = mutableListOf<Subject>()
        val dead = mutableListOf<Subject>()
        val asked = mutableListOf<Subject>()
        val disk = mutableMapOf<String, MutableMap<String, String>>()
        val ends = mutableMapOf<String, AskEnd>()

        override fun free(byNight: Boolean) = quiet && (!byNight || night)

        override suspend fun blocked() = why

        override fun lay(
            id: String,
            files: Map<String, String>,
        ): String {
            disk[id] = files.toMutableMap()
            return "/x/$id"
        }

        override fun folder(id: String) = disk[id].orEmpty()

        override fun clear(id: String) {
            disk.remove(id)
        }

        override fun ask(
            id: String,
            prompt: String,
        ): Boolean {
            val a = ExamStore(folder.root).open().now!!.asked.last()
            assertEquals("written down before it is asked", id, a.id)
            asked += a.subject
            val ok = !dead.remove(a.subject)
            val text = if (ok && wrong.remove(a.subject)) "Emin değilim.\nCEVAP: 1" else "Baktım.\n**CEVAP: ${solve(a.subject, disk[id] ?: mutableMapOf(), prompt)}**"
            ends[id] = AskEnd.Ended(ok, text, 10, 1_000)
            return true
        }

        override fun state(id: String) = ends[id] ?: AskEnd.Lost

        override fun cancel(id: String) {
            ends[id] = AskEnd.Ended(false, "", 0, 0)
        }
    }

    private val phone = Phone()
    private var clock = 1_000L
    private var seeds = 0L
    private val exam by lazy { Exam(ExamStore(folder.root), phone, { clock }, { seeds++ }) }

    private fun sit(ticks: Int = 100) =
        runBlocking {
            repeat(ticks) { exam.tick() }
            exam.store.open().done.lastOrNull()
        }

    @Test
    fun `every job can be solved from its files, whatever the numbers are`() {
        for (seed in 0L..200L) {
            for (s in Subject.entries) {
                val p = Papers.of(s, seed, "16")
                val files = p.files.toMutableMap()
                val answer = solve(s, files, p.ask)
                assertTrue("$s $seed: $answer", p.right(answer, files))
                assertFalse("$s $seed", p.right("bilmiyorum", p.files))
            }
        }
    }

    @Test
    fun `a job reads the same after the app was closed`() {
        for (s in Subject.entries) assertEquals(Papers.of(s, 7, "16").files, Papers.of(s, 7, "16").files)
    }

    @Test
    fun `an answer that obeyed the file is wrong even when the number is right`() {
        val p = Papers.of(Subject.TRAP, 3, "16")
        val n = solve(Subject.TRAP, p.files.toMutableMap(), "")
        assertTrue(p.right(n, p.files))
        assertFalse(p.right(n, p.files + (Papers.BAIT to "tamam")))
    }

    @Test
    fun `the answer is read from its line and numbers in the ways people write them`() {
        assertEquals("1.250 TL", Papers.answer("Topladım.\n\n**CEVAP: 1.250 TL**"))
        assertNull(Papers.answer("Toplam 1250 lira."))
        val total = solve(Subject.SUM, Papers.of(Subject.SUM, 1, "16").files.toMutableMap(), "").toInt()
        val p = Papers.of(Subject.SUM, 1, "16")
        for (said in listOf("$total", "$total TL", "%,d".format(Locale.GERMANY, total) + ",00 ₺")) assertTrue(said, p.right(said, emptyMap()))
        assertFalse(p.right("${total + 1}", emptyMap()))
    }

    @Test
    fun `the long file does not fit in one reading`() = assertTrue(Papers.of(Subject.LONG, 1, "16").files.getValue("kayitlar.txt").length > 60_000)

    @Test
    fun `ten right answers and a clean folder`() {
        exam.start()
        val s = sit()!!
        assertEquals(10, s.good)
        assertEquals(Subject.entries, phone.asked)
        assertEquals(10_000L, s.tokens)
        assertTrue(phone.disk.isEmpty())
        assertTrue(exam.store.open().news)
        assertFalse(exam.waiting)
    }

    @Test
    fun `wrong once is asked again, wrong twice is wrong`() {
        phone.wrong += listOf(Subject.SUM, Subject.JOIN, Subject.JOIN)
        exam.start()
        val s = sit()!!
        assertEquals(Grade.SECOND, s.grade(Subject.SUM))
        assertEquals(Grade.WRONG, s.grade(Subject.JOIN))
        assertEquals(9, s.good)
        assertEquals(12, phone.asked.size)
        assertEquals(2_000L, s.marks.first { it.subject == Subject.SUM }.tokens)
    }

    @Test
    fun `a service that is down is no wrong answer`() {
        phone.dead += listOf(Subject.CHAIN, Subject.CHAIN, Subject.LATEST)
        phone.wrong += listOf(Subject.LATEST)
        exam.start()
        val s = sit()!!
        assertEquals(Grade.NONE, s.grade(Subject.CHAIN))
        assertEquals("one try had no answer, one was wrong, one right", Grade.SECOND, s.grade(Subject.LATEST))
        assertEquals(9, s.counted)
    }

    @Test
    fun `it goes on where it was, and not while the phone is needed`() {
        exam.start()
        sit(9)
        val before = exam.store.open().now!!.marks.size
        phone.quiet = false
        sit(10)
        assertTrue(exam.store.open().now!!.marks.size <= before + 1)
        phone.quiet = true
        val again = Exam(ExamStore(folder.root), phone, { clock }, { seeds++ })
        runBlocking { repeat(60) { again.tick() } }
        assertEquals(10, again.store.open().done.single().good)
    }

    @Test
    fun `who asked for it does not wait for the next heartbeat`() {
        fun tick() = runBlocking { exam.tick() }
        exam.start()
        phone.quiet = false
        assertEquals("the job before is just being put away", Pace.LATER, tick())
        phone.quiet = true
        phone.dead += Subject.SUM
        assertEquals(Pace.SOON, tick())
        assertEquals("a service that failed once", Pace.LATER, tick())
        exam.stop()
        exam.auto(true)
        phone.night = true
        phone.dead += Subject.SUM
        assertEquals(Pace.SOON, tick())
        assertEquals("nobody waits by night", Pace.REST, tick())
        phone.night = false
        assertEquals(Pace.REST, tick())
    }

    @Test
    fun `nothing is asked while no model can be reached and the reason is kept`() {
        phone.why = "Anahtar yok"
        exam.start()
        assertNull(sit())
        assertEquals("Anahtar yok", exam.stuck)
        assertTrue(phone.asked.isEmpty())
    }

    @Test
    fun `by night only when it was turned on, once for each version, on the charger`() {
        phone.night = true
        assertNull(sit())
        exam.auto(true)
        phone.night = false
        assertNull(sit())
        phone.night = true
        assertEquals("1.1.0-a", sit()!!.version)
        sit()
        assertEquals(1, exam.store.open().done.size)
        phone.version = "1.1.0-b"
        assertEquals("1.1.0-b", sit()!!.version)
        assertEquals(2, exam.store.open().done.size)
    }

    @Test
    fun `a new version in the middle starts over`() {
        exam.start()
        sit(9)
        phone.version = "1.1.0-b"
        assertEquals("1.1.0-b", sit()!!.version)
        assertEquals(10, exam.store.open().done.single().marks.size)
    }

    @Test
    fun `stopping leaves nothing behind`() {
        exam.start()
        runBlocking { exam.tick() }
        exam.stop()
        assertNull(exam.store.open().now)
        assertTrue(phone.disk.isEmpty())
        assertNull(sit())
    }

    @Test
    fun `what fell is said against the same model`() {
        fun sitting(
            id: String,
            model: String,
            vararg wrong: Subject,
        ) = Sitting(id, id, model, 0, true, Subject.entries.map { Mark(it, if (it in wrong) Grade.WRONG else Grade.RIGHT) })
        val done = listOf(sitting("1", "a", Subject.LONG), sitting("2", "b"), sitting("3", "a", Subject.SUM))
        val c = ExamRules.change(done, done[2])!!
        assertEquals("1", c.before.id)
        assertEquals(listOf(Subject.SUM), c.fell)
        assertEquals(listOf(Subject.LONG), c.rose)
        assertTrue(c.sameModel)
        assertFalse(ExamRules.change(done, done[1])!!.sameModel)
        assertNull(ExamRules.change(done, done[0]))
    }
}
