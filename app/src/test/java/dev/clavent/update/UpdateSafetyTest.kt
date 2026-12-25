package dev.clavent.update

import android.content.Context
import dev.clavent.assistant.Narration
import dev.clavent.automation.PlainTestApplication
import dev.clavent.backup.BackupCatalog
import dev.clavent.decision.DecisionConfig
import dev.clavent.decision.DecisionService
import dev.clavent.futures.FuturesSettingsTest
import dev.clavent.futures.SqliteFuturesStore
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.WorkMode
import dev.clavent.selfadb.PrivilegedBackendChoice
import dev.clavent.settings.AppSettings
import dev.clavent.voice.ReadVoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * Update safety (docs/update-safety.md): an in-place `adb install -r` keeps this device's files, so every
 * exported Room schema must exist (no version skipped on the way to the current one) and the values older
 * builds wrote into SharedPreferences must still parse into the current model — or fall back to the safe
 * default — instead of crashing the first start after the update.
 */
class UpdateSafetyTest {
    private data class RoomDb(
        val module: String,
        val fqcn: String,
        val dbName: String,
        val currentVersion: Int,
    )

    private val roomDbs =
        listOf(
            RoomDb("data", "dev.clavent.budget.db.BudgetDatabase", "budget.db", BackupCatalog.SCHEMA_BUDGET_DB),
            RoomDb("memory", "dev.clavent.memory.db.MemoryDatabase", "memory.db", BackupCatalog.SCHEMA_MEMORY_DB),
            RoomDb("health", "dev.clavent.health.db.HealthDatabase", "health.db", BackupCatalog.SCHEMA_HEALTH_DB),
        )

    private fun schemaDir(module: String): File =
        listOf(File("../$module/schemas"), File("$module/schemas"))
            .firstOrNull { it.isDirectory }
            ?: error("no schemas directory for $module (working dir ${File(".").absolutePath})")

    @Test fun everyRoomVersionHasAnExportedSchemaAndNoVersionIsSkipped() {
        val hash = Regex(""""identityHash":\s*"([0-9a-f]+)"""")
        roomDbs.forEach { db ->
            val dir = schemaDir(db.module).resolve(db.fqcn)
            assertTrue("$dir is missing", dir.isDirectory)
            assertEquals(
                "${db.dbName}: exported schemas must be exactly 1..${db.currentVersion}",
                (1..db.currentVersion).map { "$it.json" }.toSet(),
                dir.listFiles().orEmpty().map { it.name }.toSet(),
            )
            // Every version carries an identityHash Room can validate against. Hashes need not differ per
            // version: Budget v4 -> v5 is a data-only migration (amounts x100), so 4.json and 5.json share one.
            (1..db.currentVersion).forEach { v ->
                val text = dir.resolve("$v.json").readText()
                assertTrue("$dir/$v.json reports a wrong version", text.contains(""""version": $v"""))
                hash.find(text) ?: error("no identityHash in $dir/$v.json")
            }
        }
    }

    @Test fun backupCatalogSchemaVersionsMatchTheRoomVersions() {
        roomDbs.forEach { db ->
            assertEquals(db.dbName, db.currentVersion, BackupCatalog.SCHEMA_VERSIONS[db.dbName])
        }
        assertEquals(SqliteFuturesStore.DB_VERSION, BackupCatalog.SCHEMA_FUTURES_DB)
    }

    private fun settingsWith(vararg stored: Pair<String, Any?>): AppSettings {
        val prefs = FuturesSettingsTest.FakePrefs()
        stored.forEach { (key, value) -> prefs.values[key] = value }
        return AppSettings(prefs)
    }

    @Test fun approvalAndThemeKeysWrittenByOlderBuildsStillParse() {
        val settings =
            settingsWith(
                "workMode" to WorkMode.AUTONOMOUS.name,
                "theme" to "DARK",
                "narration" to "EVERY",
                "readVoice" to "PIPER",
                "privilegedBackend" to PrivilegedBackendChoice.SELF_ADB_ONLY.name,
            )
        assertEquals(WorkMode.AUTONOMOUS, settings.workMode.value)
        assertEquals(AppSettings.Theme.DARK, settings.theme.value)
        assertEquals(ReadVoice.PIPER, settings.readVoice.value)
        assertEquals(PrivilegedBackendChoice.SELF_ADB_ONLY, settings.privilegedBackend.value)
    }

    @Test fun unknownLegacyEnumValuesFallBackToSafeDefaultsInsteadOfCrashing() {
        val settings =
            settingsWith(
                "workMode" to "FULL_APPROVAL",
                "theme" to "AMOLED",
                "narration" to "ALL",
                "readVoice" to "PIPER_V2",
                "privilegedBackend" to "ROOT_ONLY",
            )
        assertEquals(WorkMode.ASK, settings.workMode.value)
        assertEquals(AppSettings.Theme.SYSTEM, settings.theme.value)
        assertEquals(Narration.SHORT, settings.narration.value)
        assertEquals(ReadVoice.ANDROID, settings.readVoice.value)
        assertEquals(PrivilegedBackendChoice.BOTH_SHIZUKU_FIRST, settings.privilegedBackend.value)
    }

    @Test fun anOldEngineChoiceIsMigratedToDshOnceAndRewritten() {
        val claudePrefs = FuturesSettingsTest.FakePrefs()
        claudePrefs.values["engine"] = AppSettings.ENGINE_CLAUDE
        claudePrefs.values["engineMigratedToDsh"] = false
        assertEquals(AppSettings.ENGINE_DSH, AppSettings(claudePrefs).engine.value)
        assertEquals(AppSettings.ENGINE_DSH, claudePrefs.values["engine"])
        assertEquals(true, claudePrefs.values["engineMigratedToDsh"])

        val settled = settingsWith("engine" to AppSettings.ENGINE_OPENCODE, "engineMigratedToDsh" to true)
        assertEquals(AppSettings.ENGINE_DSH, settled.engine.value)
    }

    @Test fun anOldDecisionJsonKeepsItsFieldsAndGainsTheNewDefaults() {
        val settings = settingsWith("decision" to """{"enabled":true,"service":"OPENROUTER"}""")
        val decision = settings.decision.value
        assertTrue(decision.enabled)
        assertEquals(DecisionService.OPENROUTER, decision.service)
        assertEquals("", decision.customUrl)
        assertTrue(
            decision.filter && decision.screenState && decision.describedTap && decision.intent && decision.routes,
        )
    }

    @Test fun decisionJsonWithUnknownKeysStillParses() {
        val settings = settingsWith("decision" to """{"enabled":true,"service":"TYPESAFE","futureField":42}""")
        assertTrue(settings.decision.value.enabled)
    }

    @Test fun corruptDecisionJsonFallsBackToOffInsteadOfCrashing() {
        assertEquals(DecisionConfig(), settingsWith("decision" to "{not json").decision.value)
        assertEquals(
            DecisionConfig(),
            settingsWith("decision" to """{"enabled":true,"service":"DISCONTINUED"}""").decision.value,
        )
    }

    @Test fun aFreshInstallStillGetsTheSafeDefaults() {
        val settings = settingsWith()
        assertEquals(WorkMode.ASK, settings.workMode.value)
        assertEquals(AppSettings.Theme.SYSTEM, settings.theme.value)
        assertEquals(AppSettings.ENGINE_DSH, settings.engine.value)
        assertEquals(DecisionConfig(), settings.decision.value)
    }
}

/** The `fullApproval` boolean lives in the `approvals` prefs file ApprovalCenter owns; it must survive a restart. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = PlainTestApplication::class)
class FullApprovalPersistenceTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun center() = ApprovalCenter(context, iconRes = 0, channelNameRes = 0, allowRes = 0, denyRes = 0)

    private fun approvalsPrefs() = context.getSharedPreferences("approvals", Context.MODE_PRIVATE)

    @Test fun aStoredFullApprovalIsStillOnAfterARestart() {
        approvalsPrefs().edit().clear().putBoolean("fullApproval", true).commit()
        assertTrue(center().fullActive.value)
    }

    @Test fun turningFullApprovalOffPersistsAcrossACenters() {
        approvalsPrefs().edit().clear().putBoolean("fullApproval", true).commit()
        center().setFull(false)
        assertFalse(approvalsPrefs().getBoolean("fullApproval", true))
        assertFalse(center().fullActive.value)
    }

    @Test fun aMissingFullApprovalKeyDefaultsToOff() {
        approvalsPrefs().edit().clear().commit()
        assertFalse(center().fullActive.value)
    }
}
