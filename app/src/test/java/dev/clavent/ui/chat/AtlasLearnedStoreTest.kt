package dev.clavent.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AtlasLearnedStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `what is learned survives a new store on the same file`() {
        val f = tmp.root.resolve("atlas/learned.json")
        var now = 0L
        AtlasLearnedStore(f) { now }.observe("com.whatsapp", AtlasLearning.Kind.CONTACT, "Ayşe")
        now = 86_400_000L
        AtlasLearnedStore(f) { now }.observe("com.whatsapp", AtlasLearning.Kind.CONTACT, "Ayşe")
        val items = AtlasLearnedStore(f).all()
        assertEquals(1, items.size)
        assertEquals(2, items[0].count)
    }

    @Test fun `forget drops one app or all`() {
        val f = tmp.root.resolve("learned.json")
        val s = AtlasLearnedStore(f) { 0L }
        s.observe("a", AtlasLearning.Kind.MEDIA, "x")
        s.observe("b", AtlasLearning.Kind.MEDIA, "y")
        s.forget("a")
        assertEquals(listOf("b"), AtlasLearnedStore(f).all().map { it.pkg })
        s.forget()
        assertTrue(AtlasLearnedStore(f).all().isEmpty())
    }
}
