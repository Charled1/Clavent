package dev.clavent.sports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0046: only football is on at first; choices survive a sport being switched off. */
class SportsPrefsTest {
    @Test
    fun `defaults are football on, two leagues followed, no team, default alerts, lock card on`() {
        val p = SportsPrefs(MemoryKv())
        assertTrue(p.enabled(Sport.FOOTBALL))
        assertFalse(p.enabled(Sport.BASKETBALL))
        assertFalse(p.enabled(Sport.VOLLEYBALL))
        assertEquals(setOf("tur.1", "uefa.champions", "el.E", "tvf.efeler", "tvf.sultanlar"), p.followed())
        assertNull(p.favorite(Sport.FOOTBALL))
        assertEquals(NotifyLevel.DEFAULT, p.notify(Sport.FOOTBALL))
        assertTrue(p.lockCard())
    }

    @Test
    fun `switching a sport off keeps its team and leagues for when it comes back`() {
        val kv = MemoryKv()
        val p = SportsPrefs(kv)
        p.setFavorite(Sport.FOOTBALL, FavTeam("432", "Galatasaray", "tur.1"))
        p.setFollowed("eng.1", true)
        p.setFollowed("uefa.champions", false)
        p.setEnabled(Sport.FOOTBALL, false)
        p.setNotify(Sport.FOOTBALL, NotifyLevel.EVERY)
        val again = SportsPrefs(kv)
        assertFalse(again.enabled(Sport.FOOTBALL))
        assertEquals(FavTeam("432", "Galatasaray", "tur.1"), again.favorite(Sport.FOOTBALL))
        assertEquals(setOf("tur.1", "eng.1", "el.E", "tvf.efeler", "tvf.sultanlar"), again.followed())
        assertEquals(NotifyLevel.EVERY, again.notify(Sport.FOOTBALL))
        again.setFavorite(Sport.FOOTBALL, null)
        assertNull(SportsPrefs(kv).favorite(Sport.FOOTBALL))
    }

    @Test
    fun `leagues are chosen per sport, an older football choice is kept and basketball gets its own default`() {
        val kv = MemoryKv().apply { put("followed", "eng.1,tur.1") }
        val p = SportsPrefs(kv)
        assertEquals(setOf("eng.1", "tur.1", "el.E", "tvf.efeler", "tvf.sultanlar"), p.followed())
        p.setFollowed("el.E", false)
        p.setFollowed("nba", true)
        assertEquals(setOf("eng.1", "tur.1", "nba", "tvf.efeler", "tvf.sultanlar"), SportsPrefs(kv).followed())
        p.setFollowed("ger.1", true)
        assertEquals(setOf("eng.1", "tur.1", "ger.1", "nba", "tvf.efeler", "tvf.sultanlar"), SportsPrefs(kv).followed())
    }

    @Test
    fun `every change ticks the version`() {
        val p = SportsPrefs(MemoryKv())
        val v = p.version.value
        p.setLockCard(false)
        assertTrue(p.version.value > v)
        assertFalse(p.lockCard())
    }
}
