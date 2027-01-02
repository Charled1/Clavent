package dev.clavent.backup

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Process
import dev.clavent.BuildConfig
import dev.clavent.ClaventApp
import dev.clavent.goals.GoalHost
import dev.clavent.goals.GoalStore
import dev.clavent.health.KeystoreFieldCipher
import dev.clavent.mind.MindHost
import dev.clavent.opportunity.OppHost
import dev.clavent.opportunity.OppStore
import dev.clavent.settings.SecretStore
import dev.clavent.signal.MindStore
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/**
 * The device side (ADR-0062, portable section ADR-0068): create/open
 * entry points, and the restart a restore ends with. Password arrays passed here are wiped before
 * returning, on success and on failure alike. Secrets enter a backup only when the user opted in
 * ([create]s `includeSecrets`, default off); the self-ADB key never does (ADR-0063).
 */
object DeviceBackup {
    private const val RESTART_REQUEST = 4101
    private const val RESTART_DELAY_MS = 300L

    fun catalog(): BackupCatalog = BackupCatalog.DEFAULT

    fun create(
        context: Context,
        password: CharArray,
        out: OutputStream,
        includeSecrets: Boolean = false,
    ) {
        val work = File(context.cacheDir, "backup-create-" + UUID.randomUUID()).apply { mkdirs() }
        try {
            createInto(context, password, out, work, includeSecrets)
        } finally {
            password.fill('\u0000')
            work.deleteRecursively()
        }
    }

    fun open(
        context: Context,
        input: InputStream,
        password: CharArray,
    ): OpenedBackup =
        try {
            val stores =
                PortableRestoreStores(
                    healthCipher = KeystoreFieldCipher(),
                    secretStore = SecretStore(context),
                )
            BackupOpener.open(input, password, context.cacheDir, catalog(), stores = stores)
        } finally {
            password.fill('\u0000')
        }

    fun targets(context: Context): BackupTargets {
        val databasesDir =
            context.getDatabasePath(BackupCatalog.KNOWN_DATABASES.first()).parentFile
                ?: File(context.filesDir.parentFile, "databases")
        val sharedPrefsDir = File(context.filesDir.parentFile, "shared_prefs")
        return BackupTargets(databasesDir, sharedPrefsDir, context.filesDir)
    }

    /** Relaunches the app process so Room and SharedPreferences reload the restored files. */
    fun restart(context: Context) {
        val launch =
            context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP,
                )
            } ?: return
        val pending =
            PendingIntent.getActivity(
                context,
                RESTART_REQUEST,
                launch,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val alarm = context.getSystemService(AlarmManager::class.java)
        alarm.set(AlarmManager.RTC, System.currentTimeMillis() + RESTART_DELAY_MS, pending)
        Process.killProcess(Process.myPid())
    }

    /** What this phone's key sealed goes as a readable copy: the goals' plans (ADR-0106), the opportunity corner (ADR-0112) and Proaktif's memory (ADR-0068). */
    private fun unsealed(
        context: Context,
        work: File,
    ): List<Pair<File, String>> {
        val app = context.applicationContext as? ClaventApp ?: return emptyList()
        val plan = "${GoalHost.DIR}/${GoalStore.EXPORT}"
        val mind = "${MindHost.DIR}/${MindStore.EXPORT}"
        val corner = "${OppHost.DIR}/${OppStore.EXPORT}"
        app.goals.goals.store.export(File(work, plan))
        app.opportunity.corner.store.export(File(work, corner))
        app.mind.store.export(File(work, mind))
        return listOf(plan, mind, corner).map { File(work, it) to "${BackupArchive.DIR_FILES}/$it" }.filter { it.first.isFile }
    }

    private fun createInto(
        context: Context,
        password: CharArray,
        out: OutputStream,
        work: File,
        includeSecrets: Boolean,
    ) {
        val databases = BackupCollector.copyDatabases(context, File(work, BackupArchive.DIR_DATABASES))
        val prefs = BackupCollector.copyPrefs(context, File(work, BackupArchive.DIR_PREFS))
        // First: opening a store takes in the readable copy an earlier restore left, so no file goes in twice.
        val readable = unsealed(context, work)
        val files = BackupCollector.collectSelectedFiles(context.filesDir) + readable
        val portable = portableSection(databases, context, work, includeSecrets)
        val entries = databases.map { it.first } + prefs.map { it.first } + files + portable.entries
        checkTotalSize(entries)
        val manifest =
            BackupManifest(
                format = BackupManifest.FORMAT,
                appVersion = BuildConfig.VERSION_NAME,
                createdAtEpochMs = System.currentTimeMillis(),
                databases = databases.map { it.second },
                sharedPrefs = prefs.map { it.second },
                files = files.map { (file, entry) -> BackupManifest.FileEntry(entry, file.length()) },
                portable = portable.info,
                appId = context.packageName,
            )
        val zip = File(work, "backup.zip")
        BackupArchive.writeZip(zip, manifest, entries)
        BackupCrypto().encrypt(zip, password, out)
    }

    /** The portable zip entry and its manifest line, or nothing when there is nothing to carry over. */
    private fun portableSection(
        databases: List<Pair<Pair<File, String>, BackupManifest.Db>>,
        context: Context,
        work: File,
        includeSecrets: Boolean,
    ): PortableSection {
        val stagedHealth = databases.firstOrNull { it.second.name == PortableBackup.HEALTH_DB }?.first?.first
        val data =
            PortableBackup.build(
                healthDb = stagedHealth,
                cipher = KeystoreFieldCipher(),
                secrets = SecretStore(context),
                includeSecrets = includeSecrets,
            )
        if (data.health.isEmpty() && data.secrets.isEmpty()) return PortableSection(emptyList(), null)
        val file =
            File(work, BackupArchive.ENTRY_PORTABLE).apply { writeText(PortableBackup.encode(data)) }
        val info =
            BackupManifest.Portable(
                entry = BackupArchive.ENTRY_PORTABLE,
                includesSecrets = data.secrets.isNotEmpty(),
                healthRows = data.health.size,
                secretCount = data.secrets.size,
            )
        return PortableSection(listOf(file to BackupArchive.ENTRY_PORTABLE), info)
    }

    private data class PortableSection(
        val entries: List<Pair<File, String>>,
        val info: BackupManifest.Portable?,
    )

    private fun checkTotalSize(entries: List<Pair<File, String>>) {
        val total = entries.sumOf { it.first.length() }
        if (total > BackupArchive.MAX_EXTRACT_BYTES) {
            throw BackupException(BackupFailure.IO, "selected data is larger than a backup can hold")
        }
    }
}
