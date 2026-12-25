package dev.clavent.policy

import android.content.Context
import android.os.SystemClock
import dev.clavent.ui.ScreenshotTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * Device finding (release build): an HOUR grant answered a call ("Grant-answered … via HOUR grant")
 * while Settings showed "Aktif izin yok". The store's list must reflect what is persisted on disk,
 * re-read on refresh, so a grant written by another process (or before a restart) is listed here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class ApprovalGrantsStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before fun resetShared() {
        val cls = ApprovalGrantsStore::class.java
        val inOuter = cls.declaredFields.firstOrNull { it.name == "instance" }
        if (inOuter != null) {
            inOuter.isAccessible = true
            inOuter.set(null, null)
            return
        }
        val companionField = cls.getDeclaredField("Companion")
        companionField.isAccessible = true
        val companion = companionField.get(null)
        val instanceField = companion.javaClass.declaredFields.first { it.name == "instance" }
        instanceField.isAccessible = true
        instanceField.set(companion, null)
    }

    private fun scope() =
        TaskCalls.ApprovalScope(
            "screen_type",
            "com.whatsapp",
            "WhatsApp",
            TaskCalls.ApprovalScope.Kind.SCREEN,
            "SEND",
            null,
        )

    @Test fun refreshPicksUpGrantsPersistedElsewhere() {
        val store = ApprovalGrantsStore.shared(context)
        assertTrue(store.actives.value.isEmpty())
        val file = File(context.filesDir, "approval_grants.json")
        val other =
            ApprovalGrants(
                wall = { System.currentTimeMillis() },
                elapsed = { SystemClock.elapsedRealtime() },
            )
        other.create(scope(), GrantSpan.HOUR, turnKey = null, origin = "card")
        file.writeText(ApprovalGrants.encodePersisted(other.live()))
        store.refresh()
        assertEquals(1, store.actives.value.size)
        assertEquals(GrantSpan.HOUR, store.actives.value.single().span)
        file.writeText(ApprovalGrants.encodePersisted(emptyList()))
        store.refresh()
        assertTrue(store.actives.value.isEmpty())
    }

    /**
     * G-1: revoking is fail-closed. When the revoke cannot be persisted (the storage tmp path is
     * blocked), the grant must stay revoked in memory, a [ApprovalGrantsStore.refresh] re-reading
     * the still-stale file must not resurrect it, and the next refresh after the block clears
     * retries the persist so the file no longer carries it either.
     */
    @Test fun revokedGrantStaysRevokedWhenPersistFailsAndRefreshFollows() {
        val store = ApprovalGrantsStore.shared(context)
        val record = store.grants.create(scope(), GrantSpan.HOUR, turnKey = null, origin = "card")
        assertEquals(1, store.actives.value.size)
        val file = File(context.filesDir, "approval_grants.json")
        assertTrue(file.isFile)
        assertTrue(file.readText().contains(record.id))
        // A directory at the temp path makes every persist fail while the grants file stays stale.
        val tmpBlocker = File(context.filesDir, "approval_grants.json.tmp")
        assertTrue(tmpBlocker.mkdir())
        try {
            store.revoke(record.id)
            assertTrue(store.actives.value.isEmpty())
            store.refresh()
            assertTrue("revoked grant resurrected by refresh", store.actives.value.isEmpty())
            assertFalse(store.grants.answerExplicit(scope()) is GrantAnswer.Answered)
        } finally {
            assertTrue(tmpBlocker.delete())
        }
        store.refresh()
        assertTrue(store.actives.value.isEmpty())
        assertFalse(file.readText().contains(record.id))
    }

    @Test fun createdGrantSurvivesAStoreRestart() {
        val store = ApprovalGrantsStore.shared(context)
        store.grants.create(scope(), GrantSpan.HOUR, turnKey = null, origin = "card")
        assertEquals(1, store.actives.value.size)
        resetShared()
        val restarted = ApprovalGrantsStore.shared(context)
        assertEquals(1, restarted.actives.value.size)
        assertEquals(GrantSpan.HOUR, restarted.actives.value.single().span)
    }
}
