package dev.clavent.settings

import android.content.SharedPreferences
import android.content.SharedPreferences.OnSharedPreferenceChangeListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Personal archive files opt-in (ADR-0073): everything off, and no source picked, until the user says so. */
class ArchiveFilesSettingsTest {
    private class FakeEditor(
        private val values: MutableMap<String, Any?>,
    ) : SharedPreferences.Editor {
        private val pending = mutableMapOf<String, Any?>()

        override fun putString(
            key: String,
            value: String?,
        ) = also { pending[key] = value }

        override fun putStringSet(
            key: String,
            values: MutableSet<String>?,
        ) = also { pending[key] = values }

        override fun putInt(
            key: String,
            value: Int,
        ) = also { pending[key] = value }

        override fun putLong(
            key: String,
            value: Long,
        ) = also { pending[key] = value }

        override fun putFloat(
            key: String,
            value: Float,
        ) = also { pending[key] = value }

        override fun putBoolean(
            key: String,
            value: Boolean,
        ) = also { pending[key] = value }

        override fun remove(key: String) = also { pending[key] = REMOVED }

        override fun clear(): SharedPreferences.Editor {
            pending.clear()
            values.clear()
            return this
        }

        override fun commit(): Boolean {
            flush()
            return true
        }

        override fun apply() = flush()

        private fun flush() {
            pending.forEach { (key, value) -> if (value === REMOVED) values.remove(key) else values[key] = value }
            pending.clear()
        }

        private companion object {
            val REMOVED = Any()
        }
    }

    private class FakePreferences(
        private val values: MutableMap<String, Any?> = mutableMapOf(),
    ) : SharedPreferences {
        override fun getAll(): MutableMap<String, *> = values

        override fun getString(
            key: String,
            defValue: String?,
        ): String? = values[key] as? String ?: defValue

        override fun getStringSet(
            key: String,
            defValues: MutableSet<String>?,
        ): MutableSet<String>? = defValues

        override fun getInt(
            key: String,
            defValue: Int,
        ): Int = values[key] as? Int ?: defValue

        override fun getLong(
            key: String,
            defValue: Long,
        ): Long = values[key] as? Long ?: defValue

        override fun getFloat(
            key: String,
            defValue: Float,
        ): Float = values[key] as? Float ?: defValue

        override fun getBoolean(
            key: String,
            defValue: Boolean,
        ): Boolean = values[key] as? Boolean ?: defValue

        override fun contains(key: String): Boolean = values.containsKey(key)

        override fun edit(): SharedPreferences.Editor = FakeEditor(values)

        override fun registerOnSharedPreferenceChangeListener(listener: OnSharedPreferenceChangeListener?) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(listener: OnSharedPreferenceChangeListener?) = Unit
    }

    @Test fun `the archive-files opt-in and every source default to off`() {
        val settings = AppSettings(FakePreferences())
        assertFalse(settings.archiveFilesEnabled.value)
        assertFalse(settings.archiveFilesCamera.value)
        assertFalse(settings.archiveFilesScreenshots.value)
        assertNull(settings.archiveFilesPdfFolder.value)
        assertFalse(settings.archiveFilesSourcesSelected())
    }

    @Test fun `picking a source is remembered and counts as a selected source`() {
        val prefs = FakePreferences()
        val settings = AppSettings(prefs)
        settings.setArchiveFilesEnabled(true)
        settings.setArchiveFilesCamera(true)
        settings.setArchiveFilesPdfFolder("content://tree/docs")
        assertTrue(AppSettings(prefs).archiveFilesEnabled.value)
        assertTrue(AppSettings(prefs).archiveFilesCamera.value)
        assertEquals("content://tree/docs", AppSettings(prefs).archiveFilesPdfFolder.value)
        assertTrue(settings.archiveFilesSourcesSelected())
        settings.setArchiveFilesPdfFolder(null)
        settings.setArchiveFilesCamera(false)
        assertFalse(settings.archiveFilesSourcesSelected())
    }
}
