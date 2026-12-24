package dev.clavent.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDateTime

/** B6: the pure event-trigger matching (report B.3/B.6) — notification, foreground app, charging, screen, network. */
class EventTriggerTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun event(
        kind: String,
        pkg: String? = null,
    ) = DeviceEvent(kind = kind, packageName = pkg)

    private fun trigger(
        kind: String,
        pkg: String? = null,
        contains: String? = null,
    ) = Trigger("event", packageName = pkg, contains = contains, eventKind = kind)

    @Test fun `notification events match by package and text`() {
        val byPkg = trigger(EventKinds.NOTIFICATION, pkg = "com.whatsapp")
        assertTrue(EventMatcher.matches(byPkg, event(EventKinds.NOTIFICATION, pkg = "com.whatsapp")))
        assertFalse(EventMatcher.matches(byPkg, event(EventKinds.NOTIFICATION, pkg = "com.telegram")))
        val byText = trigger(EventKinds.NOTIFICATION, contains = "fatura")
        val bill = DeviceEvent(kind = EventKinds.NOTIFICATION, title = "Fatura geldi")
        assertTrue(EventMatcher.matches(byText, bill))
        val chat = DeviceEvent(kind = EventKinds.NOTIFICATION, title = "Selam", text = "naber")
        assertFalse(EventMatcher.matches(byText, chat))
        val any = trigger(EventKinds.NOTIFICATION)
        assertTrue(EventMatcher.matches(any, event(EventKinds.NOTIFICATION, pkg = "com.x")))
    }

    @Test fun `foreground events match by package, blank package matches any`() {
        val t = trigger(EventKinds.APP_FOREGROUND, pkg = "com.whatsapp")
        assertTrue(EventMatcher.matches(t, event(EventKinds.APP_FOREGROUND, pkg = "com.whatsapp")))
        assertFalse(EventMatcher.matches(t, event(EventKinds.APP_FOREGROUND, pkg = "com.telegram")))
        val anyApp = trigger(EventKinds.APP_FOREGROUND)
        assertTrue(EventMatcher.matches(anyApp, event(EventKinds.APP_FOREGROUND, pkg = "com.telegram")))
    }

    @Test fun `charging screen and network events match by kind only`() {
        val kinds = listOf(EventKinds.CHARGING, EventKinds.SCREEN_ON, EventKinds.SCREEN_OFF, EventKinds.NETWORK)
        for (kind in kinds) {
            assertTrue(kind, EventMatcher.matches(trigger(kind), event(kind)))
            val other = kinds.first { it != kind }
            assertFalse(kind, EventMatcher.matches(trigger(kind), event(other)))
        }
        assertFalse(EventMatcher.matches(Trigger("daily", time = "08:00"), event(EventKinds.CHARGING)))
        assertFalse(EventMatcher.matches(trigger(EventKinds.CHARGING), event("bogus")))
    }

    @Test fun `dedup key is stable per posting and changes with post time`() {
        val t = trigger(EventKinds.NOTIFICATION, pkg = "com.whatsapp")

        fun posting(postTime: Long) =
            DeviceEvent(kind = EventKinds.NOTIFICATION, packageName = "com.whatsapp", key = "k1", postTime = postTime)
        assertEquals(EventMatcher.triggerKey(t, posting(100)), EventMatcher.triggerKey(t, posting(100)))
        assertFalse(EventMatcher.triggerKey(t, posting(100)) == EventMatcher.triggerKey(t, posting(200)))
        val edge = DeviceEvent(kind = EventKinds.CHARGING, postTime = 5)
        val charge = trigger(EventKinds.CHARGING)
        assertEquals(EventMatcher.triggerKey(charge, edge), EventMatcher.triggerKey(charge, edge))
    }

    @Test fun `event trigger validation`() {
        val now = LocalDateTime.of(2026, 12, 13, 12, 0)
        assertNull(trigger(EventKinds.CHARGING).problem(now))
        assertNull(trigger(EventKinds.APP_FOREGROUND).problem(now))
        assertNull(trigger(EventKinds.NOTIFICATION, pkg = "com.x").problem(now))
        assertTrue(trigger(EventKinds.NOTIFICATION).problem(now) != null)
        assertTrue(trigger("bogus").problem(now) != null)
        assertTrue(trigger("bogus").validate(now) != null)
        assertTrue(Trigger("event").problem(now) != null)
    }

    @Test fun `event trigger is never time due`() {
        val now = LocalDateTime.of(2026, 12, 13, 12, 0)
        assertFalse(trigger(EventKinds.CHARGING).isDue(now, 0))
    }

    @Test fun `event trigger describes with its kind`() {
        val text = trigger(EventKinds.CHARGING).describe { _, args -> "when:${args.firstOrNull()}" }
        assertEquals("when:charging", text)
    }

    @Test fun `event trigger and failure counter round trip through the store`() {
        val dir = tmp.newFolder("event-roundtrip")
        val saved =
            AgentTask(
                id = "ev1",
                name = "Şarj olunca özetle",
                prompt = "özetle",
                trigger = trigger(EventKinds.CHARGING),
                origin = TaskOrigin.AGENT,
                consecutiveFailures = 2,
            )
        val store = TaskStore(dir)
        store.save(listOf(saved))
        assertEquals(listOf(saved), store.all())
    }

    @Test fun `legacy tasks json decodes with event defaults`() {
        val dir = tmp.newFolder("event-legacy")
        File(dir, "tasks.json").writeText(
            """[{"id":"old1","name":"Eski","prompt":"ozet","trigger":{"type":"daily","time":"08:00"}}]""",
        )
        val task = TaskStore(dir).all().single()
        assertNull(task.trigger.eventKind)
        assertEquals(0, task.consecutiveFailures)
    }

    @Test fun `changing the event kind widens authority`() {
        val old =
            AgentTask(
                name = "a",
                prompt = "b",
                trigger = trigger(EventKinds.CHARGING),
                origin = TaskOrigin.AGENT,
            )
        assertFalse(TuneRules.widens(old, old.copy()))
        assertTrue(TuneRules.widens(old, old.copy(trigger = trigger(EventKinds.SCREEN_ON))))
        assertTrue(TuneRules.widens(old, old.copy(trigger = Trigger("daily", time = "08:00"))))
        val daily = old.copy(trigger = Trigger("daily", time = "08:00"))
        assertTrue(TuneRules.widens(daily, old.copy()))
    }
}
