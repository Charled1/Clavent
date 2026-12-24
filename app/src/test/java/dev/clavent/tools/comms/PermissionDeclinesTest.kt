package dev.clavent.tools.comms

import android.Manifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class PermissionDeclinesTest {
    private val zone = ZoneId.of("Europe/Istanbul")

    private fun at(
        day: Int,
        hour: Int,
    ): Long = LocalDateTime.of(2026, 12, day, hour, 0).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `a permission declined this morning is not asked again tonight`() {
        val store = mutableMapOf<String, Long>()
        val d = PermissionDeclines(store, clock = { at(6, 9) }, zone = zone)
        d.decline(listOf(Manifest.permission.READ_SMS))
        val later = PermissionDeclines(store, clock = { at(6, 23) }, zone = zone)
        assertTrue(later.declinedToday(listOf(Manifest.permission.READ_SMS)))
    }

    @Test
    fun `the next day the permission is asked again`() {
        val store = mutableMapOf<String, Long>()
        PermissionDeclines(store, clock = { at(6, 23) }, zone = zone).decline(listOf(Manifest.permission.READ_SMS))
        assertFalse(PermissionDeclines(store, clock = { at(7, 0) }, zone = zone).declinedToday(listOf(Manifest.permission.READ_SMS)))
    }

    @Test
    fun `declining one permission does not block another`() {
        val store = mutableMapOf<String, Long>()
        val d = PermissionDeclines(store, clock = { at(6, 9) }, zone = zone)
        d.decline(listOf(Manifest.permission.READ_SMS))
        assertFalse(d.declinedToday(listOf(Manifest.permission.READ_CONTACTS)))
        assertTrue(d.declinedToday(listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.READ_SMS)))
    }

    @Test
    fun `allowing later clears the decline`() {
        val store = mutableMapOf<String, Long>()
        val d = PermissionDeclines(store, clock = { at(6, 9) }, zone = zone)
        d.decline(listOf(Manifest.permission.READ_SMS))
        d.clear(listOf(Manifest.permission.READ_SMS))
        assertFalse(d.declinedToday(listOf(Manifest.permission.READ_SMS)))
    }

    @Test
    fun `every askable permission has its own reason line`() {
        PermissionGate.ALLOWED.forEach { assertNotNull(it, PermissionGate.reasonRes(it)) }
        assertEquals(
            PermissionGate.reasonRes(Manifest.permission.READ_CALENDAR),
            PermissionGate.reasonRes(Manifest.permission.WRITE_CALENDAR),
        )
    }

    @Test
    fun `a declined-today result tells the agent to try another way and not ask again`() {
        val text = PermissionGate.declinedText("messages")
        assertTrue(text.startsWith("PERMISSION_DECLINED"))
        assertTrue(text.contains("today"))
        assertTrue(text.contains("another way"))
    }
}
