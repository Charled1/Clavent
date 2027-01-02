package dev.clavent.social

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDateTime
import java.time.ZoneId

class PostPlanTest {
    @get:Rule val folder = TemporaryFolder()
    private val zone = ZoneId.of("Europe/Berlin")

    private fun at(
        day: Int,
        hour: Int,
        minute: Int = 0,
    ) = LocalDateTime.of(2027, 3, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

    private val agent = PostRules(Poster.AGENT)

    @Test fun hoursAndTheDaysCountMoveAPostOn() {
        assertEquals(at(3, 18), PostPlan.slot(at(3, 9), agent, emptyList(), zone))
        assertEquals(at(3, 20, 59), PostPlan.slot(at(3, 20, 59), agent, emptyList(), zone))
        assertEquals(at(4, 18), PostPlan.slot(at(3, 21), agent, emptyList(), zone))
        assertEquals(at(4, 18), PostPlan.slot(at(3, 19), agent, listOf(at(3, 18), at(3, 18, 30)), zone))
        assertEquals("a night over midnight", at(3, 23), PostPlan.slot(at(3, 9), agent.copy(from = 23, to = 2), emptyList(), zone))
        assertTrue(agent.copy(from = 23, to = 2).open(1))
        // The night the clocks jump: 02.00 to 03.00 does not exist.
        assertEquals(at(28, 3), PostPlan.slot(at(28, 1), agent.copy(from = 2, to = 5), emptyList(), zone))
    }

    @Test fun toldTenMinutesAheadAndNeverWithoutThem() {
        val p = Post("a", Network.X, "t", subject = "s", at = at(3, 19), state = PostState.WAITING)

        fun step(
            post: Post,
            now: Long,
            rules: PostRules = agent,
            held: Boolean = false,
            connected: Boolean = true,
        ) = PostPlan.step(post, rules, now, emptyList(), connected, held, zone)
        assertEquals(PostStep.Wait(at(3, 18, 50)), step(p, at(3, 9)))
        assertEquals(PostStep.Tell(at(3, 19)), step(p, at(3, 18, 50)))
        assertEquals("late is still told first", PostStep.Tell(at(3, 19, 40)), step(p, at(3, 19, 30)))
        val told = p.copy(state = PostState.TOLD, told = at(3, 19, 30))
        assertEquals(PostStep.Wait(at(3, 19, 40)), step(told, at(3, 19, 39)))
        assertEquals(PostStep.Send, step(told, at(3, 19, 40)))
        assertEquals("told at the edge goes tomorrow", PostStep.Wait(at(4, 18)), step(p.copy(state = PostState.TOLD, told = at(3, 20, 55)), at(3, 21, 5)))
        assertNull(step(told, at(3, 19, 40), held = true))
        assertEquals(PostStep.Lay, step(p, at(3, 19), agent.copy(poster = Poster.ME)))
        assertEquals("no connection: the user's own tap", PostStep.Lay, step(p, at(3, 19), connected = false))
        assertEquals(PostStep.Ask, step(p, at(3, 9), PostRules()))
        assertEquals("nobody asks where only the user can post", PostStep.Lay, step(p.copy(network = Network.TIKTOK), at(3, 19), PostRules()))
        assertEquals(PostStep.Send, step(p, at(3, 19), agent.copy(tell = false)))
    }

    private class Phone : SocialPhone {
        val said = mutableListOf<String>()
        var next: Long? = null

        override fun ask(post: Post) {
            said += "ask"
        }

        override fun lay(post: Post) {
            said += "lay"
        }

        override fun tell(
            post: Post,
            at: Long,
        ) {
            said += "tell"
        }

        override fun clear(post: Post) = Unit

        override fun wake(at: Long?) {
            next = at
        }

        override fun record(
            post: Post,
            ok: Boolean,
        ) {
            said += "record $ok ${post.state}"
        }
    }

    @Test fun oneAnswerForTheAccountThenEverythingByItself() {
        var now = at(3, 12)
        val phone = Phone()
        val sent = mutableListOf<String>()
        val book = SocialBook(folder.root.resolve("social.json"))
        val desk =
            SocialDesk(book, { SocialToken("t") }, { p, _ ->
                sent += p.text
                "https://x.com/i/status/1"
            }, phone, { false }, { now }, { zone })
        assertTrue(desk.draft(Network.X, "", "gezi", null, null).isFailure)
        assertTrue("no subject of the agent's own", desk.draft(Network.X, "Clavent'i dene", " ", null, null).isFailure)
        assertTrue(desk.draft(Network.X, "ü".repeat(281), "gezi", null, null).isFailure)
        desk.draft(Network.X, "bir", "gezi", null, null)
        assertEquals(listOf("ask"), phone.said)
        desk.choose(Network.X, Poster.AGENT)
        assertEquals(at(3, 17, 50), phone.next)
        desk.draft(Network.X, "iki", "gezi", null, null)
        desk.draft(Network.X, "üç", "gezi", null, null)
        assertEquals("asked once", 1, phone.said.count { it == "ask" })
        while (sent.size < 3) now =
            phone.next!!.also { check(it > now) }.also {
                now = it
                desk.look()
            }
        assertEquals(listOf("bir", "iki", "üç"), sent)
        assertEquals("two a day, the third the next day", at(4, 18), now)
        assertTrue(book.state().posts.all { it.state == PostState.SENT })
    }

    @Test fun whatMayBeOutThereIsNotSentAgain() {
        var now = at(3, 19)
        val phone = Phone()
        var calls = 0
        val book = SocialBook(folder.root.resolve("social.json"))
        val desk =
            SocialDesk(book, { SocialToken("t") }, { _, _ ->
                calls++
                throw SocialException(SocialTrouble.UNSURE)
            }, phone, { false }, { now }, { zone })
        desk.rules(Network.X) { it.copy(poster = Poster.AGENT, tell = false) }
        val id = desk.draft(Network.X, "bir", "gezi", null, null).getOrThrow().id
        assertEquals(PostState.UNSURE, book.post(id)!!.state)
        now += 60_000
        desk.look()
        assertEquals(1, calls)
        // The app died between sending and writing down the answer.
        book.change { s -> s.copy(posts = s.posts.map { it.copy(state = PostState.SENDING) }) }
        desk.recover()
        assertEquals(PostState.UNSURE to 1, book.post(id)!!.state to calls)
    }

    @Test fun stoppedStaysStoppedAndNewWordsAreToldAgain() {
        var now = at(3, 18)
        val phone = Phone()
        val sent = mutableListOf<String>()
        val book = SocialBook(folder.root.resolve("social.json"))
        val desk =
            SocialDesk(book, { SocialToken("t") }, { p, _ ->
                sent += p.text
                "l"
            }, phone, { false }, { now }, { zone })
        desk.choose(Network.X, Poster.AGENT)
        val a = desk.draft(Network.X, "bir", "gezi", null, null).getOrThrow().id
        val b = desk.draft(Network.X, "iki", "gezi", null, null).getOrThrow().id
        assertTrue(desk.stop(a))
        now = at(3, 18, 9)
        assertTrue(desk.edit(b, "iki buçuk"))
        now = at(3, 18, 11)
        desk.look()
        assertTrue(sent.isEmpty())
        now = at(3, 18, 19)
        desk.look()
        assertEquals(listOf("iki buçuk"), sent)
        assertFalse(desk.stop(b))
    }

    @Test fun aBrokenFileIsSetAside() {
        val file = folder.root.resolve("social.json").apply { writeText("{") }
        assertEquals(SocialState(), SocialBook(file).state())
        assertEquals("{", folder.root.resolve("social.json.bozuk").readText())
    }

    @Test fun lengthsAreTheNetworksOwn() {
        assertEquals(23 + 4, postLength(Network.X, "bak https://ornek.com/${"a".repeat(90)}"))
        assertEquals(2, postLength(Network.X, "界"))
        assertEquals(3, postLength(Network.BLUESKY, "ağa"))
    }

    @Test fun `where the agent cannot sign in yet the user is not asked who posts`() {
        val phone = Phone()
        val desk = SocialDesk(SocialBook(folder.root.resolve("kapali.json")), { null }, { _, _ -> error("never sent") }, phone, { false }, { at(3, 12) }, { zone }, opens = { false })
        assertEquals(PostState.WAITING, desk.draft(Network.X, "merhaba", "konu", null, null).getOrThrow().state)
        assertEquals(listOf("lay"), phone.said)
        assertFalse(desk.agentMay(Network.X))
        assertEquals("https://x.com/intent/tweet?text=s%C3%BCt%20%26%20bal", SocialApps.xPage("süt & bal"))
        assertFalse("no sign-in is offered without an id", Network.entries.any(SocialApps::opens))
    }
}
