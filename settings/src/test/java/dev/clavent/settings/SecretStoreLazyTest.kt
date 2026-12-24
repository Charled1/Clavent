package dev.clavent.settings

import android.content.SharedPreferences
import android.content.SharedPreferences.OnSharedPreferenceChangeListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/**
 * Cold start (perf report #3): constructing the secret store must touch neither the prefs file nor
 * the Android Keystore; the key loads only when a stored secret is actually decrypted.
 */
class SecretStoreLazyTest {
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
            pending.forEach { (key, value) ->
                if (value === REMOVED) values.remove(key) else values[key] = value
            }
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
        ): Int = defValue

        override fun getLong(
            key: String,
            defValue: Long,
        ): Long = defValue

        override fun getFloat(
            key: String,
            defValue: Float,
        ): Float = defValue

        override fun getBoolean(
            key: String,
            defValue: Boolean,
        ): Boolean = defValue

        override fun contains(key: String): Boolean = values.containsKey(key)

        override fun edit(): SharedPreferences.Editor = FakeEditor(values)

        override fun registerOnSharedPreferenceChangeListener(listener: OnSharedPreferenceChangeListener?) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(listener: OnSharedPreferenceChangeListener?) = Unit
    }

    private class CountingStore {
        var prefsLoads = 0
        var keyLoads = 0
        val prefs = FakePreferences()
        val store =
            SecretStore(
                prefsProvider = {
                    prefsLoads++
                    prefs
                },
                keyLoader = {
                    keyLoads++
                    TEST_KEY
                },
            )

        companion object {
            val TEST_KEY: SecretKey =
                SecretKeySpec(ByteArray(KEY_BYTES) { it.toByte() }, "AES")
        }
    }

    @Test fun constructionTouchesNeitherPrefsNorKeystore() {
        val counting = CountingStore()
        assertEquals(0, counting.prefsLoads)
        assertEquals(0, counting.keyLoads)
    }

    @Test fun presenceChecksLoadPrefsButNeverTheKey() {
        val counting = CountingStore()
        assertFalse(counting.store.has("missing"))
        assertEquals(1, counting.prefsLoads)
        assertEquals(0, counting.keyLoads)
        assertNull(counting.store.get("missing"))
        assertEquals(0, counting.keyLoads)
        assertTrue(counting.store.names("").isEmpty())
        assertEquals(0, counting.keyLoads)
    }

    @Test fun theAesKeyIsLoadedOnceForRepeatedDecrypts() {
        val counting = CountingStore()
        // A stored but undecryptable blob: every read attempts the decrypt path (and fails soft).
        counting.prefs.edit().putString("blob", "AAAA:BBBB").commit()
        assertNull(counting.store.get("blob"))
        assertEquals(1, counting.keyLoads)
        assertNull(counting.store.get("blob"))
        assertEquals(1, counting.keyLoads)
    }

    private companion object {
        const val KEY_BYTES = 16
    }
}
