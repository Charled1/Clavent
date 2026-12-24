package dev.clavent.tools.apps

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import dev.clavent.diag.DiagLog
import kotlinx.coroutines.CancellationException

/**
 * The launcher-app list behind the package manager. That binder call can die mid-transfer on
 * HyperOS (`BadParcelableException` from a truncated parcel), so [launchable] never propagates
 * a fetch failure: it retries once, then falls back to the last successful list (or empty).
 */
class InstalledApps(
    private val context: Context,
    private val fetchLaunchable: () -> List<App> = { queryLaunchable(context.packageManager) },
    private val retryDelayMs: Long = RETRY_DELAY_MS,
    private val cache: Cache = sharedCache,
) {
    data class App(val label: String, val packageName: String)

    /**
     * The last successful list; shared process-wide by default because callers build a fresh
     * [InstalledApps] per call.
     */
    class Cache {
        @Volatile private var lastGood: List<App>? = null

        fun lastGood(): List<App>? = lastGood

        fun store(apps: List<App>) {
            lastGood = apps
        }
    }

    fun launchable(): List<App> {
        var lastFailure: Throwable? = null
        repeat(MAX_ATTEMPTS) { attempt ->
            if (attempt > 0) sleepBeforeRetry()
            val apps =
                runCatching(fetchLaunchable).getOrElse { failure ->
                    if (failure is CancellationException || failure is Error) throw failure
                    lastFailure = failure
                    null
                }
            if (apps != null) {
                cache.store(apps)
                return apps
            }
        }
        DiagLog.error(TAG, "launchable apps unavailable; using the last good list", lastFailure)
        return cache.lastGood() ?: emptyList()
    }

    private fun sleepBeforeRetry() {
        if (retryDelayMs <= 0) return
        runCatching { Thread.sleep(retryDelayMs) }.onFailure { failure ->
            if (failure is InterruptedException) Thread.currentThread().interrupt()
        }
    }

    fun label(packageName: String?): String? {
        if (packageName == null) return null
        sharedLabelCache.ensureReceiver(context)
        return sharedLabelCache.get(packageName) { labelUncached(packageName) }
    }

    private fun labelUncached(packageName: String): String? {
        val pm = context.packageManager
        return runCatching { pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString() }.getOrNull()
    }

    /** Exact label, then prefix, then substring (case-insensitive). */
    fun find(name: String): App? {
        val apps = launchable()
        return apps.firstOrNull { it.label.equals(name, true) || it.packageName.equals(name, true) }
            ?: apps.firstOrNull { it.label.startsWith(name, true) }
            ?: apps.firstOrNull { it.label.contains(name, true) }
    }

    companion object {
        private const val TAG = "apps"
        private const val RETRY_DELAY_MS = 250L
        private const val MAX_ATTEMPTS = 2
        private val sharedCache = Cache()

        private fun queryLaunchable(pm: PackageManager): List<App> {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            // Flags 0: no metadata/signature payload. MATCH_DEFAULT_ONLY is wrong here: launcher
            // activities do not declare CATEGORY_DEFAULT, so it would filter out the launchers.
            val resolved = pm.queryIntentActivities(intent, 0)
            // Dedupe by package before loading any label: one label load per package, not per activity.
            return resolved
                .distinctBy { it.activityInfo?.packageName }
                .mapNotNull { info ->
                    val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                    val label = runCatching { info.loadLabel(pm).toString().ifBlank { pkg } }.getOrDefault(pkg)
                    App(label, pkg)
                }.sortedBy { it.label.lowercase() }
        }
    }
}

private val sharedLabelCache = LabelCache()

/**
 * Process-wide LRU of package labels (perf item 8): callers build a fresh [InstalledApps] per call,
 * so the cache lives here like [InstalledApps.Cache]. Entries expire after [ttlMs] and are dropped
 * at once when the package is added, removed or replaced (see [ensureReceiver]); failed loads are
 * never cached, so a package that appears later labels on its next ask.
 */
class LabelCache(
    private val maxSize: Int = DEFAULT_MAX_SIZE,
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private data class Entry(
        val label: String,
        val storedAtMs: Long,
    )

    private val entries =
        object : LinkedHashMap<String, Entry>(maxSize, LOAD_FACTOR, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean = size > maxSize
        }

    @Volatile private var receiverRegistered = false

    fun get(
        packageName: String,
        loader: () -> String?,
    ): String? {
        val cached =
            synchronized(entries) {
                val hit = entries[packageName]
                when {
                    hit == null -> null
                    nowMs() - hit.storedAtMs < ttlMs -> hit.label
                    else -> {
                        entries.remove(packageName)
                        null
                    }
                }
            }
        if (cached != null) return cached
        val loaded = loader()
        if (loaded != null) synchronized(entries) { entries[packageName] = Entry(loaded, nowMs()) }
        return loaded
    }

    fun invalidate(packageName: String) {
        synchronized(entries) { entries.remove(packageName) }
    }

    fun clear() {
        synchronized(entries) { entries.clear() }
    }

    fun size(): Int = synchronized(entries) { entries.size }

    /** Registers the package-change receiver once, on the application context. */
    fun ensureReceiver(context: Context) {
        if (receiverRegistered) return
        synchronized(this) {
            if (receiverRegistered) return
            val filter =
                IntentFilter().apply {
                    addAction(Intent.ACTION_PACKAGE_ADDED)
                    addAction(Intent.ACTION_PACKAGE_REMOVED)
                    addAction(Intent.ACTION_PACKAGE_REPLACED)
                    addDataScheme("package")
                }
            val receiver =
                object : BroadcastReceiver() {
                    override fun onReceive(
                        receivedContext: Context?,
                        intent: Intent?,
                    ) {
                        val pkg = intent?.data?.schemeSpecificPart
                        if (pkg != null) {
                            invalidate(pkg)
                        } else {
                            clear()
                        }
                    }
                }
            runCatching { context.applicationContext.registerReceiver(receiver, filter) }
                .onSuccess { receiverRegistered = true }
        }
    }

    private companion object {
        const val DEFAULT_MAX_SIZE = 256
        const val DEFAULT_TTL_MS = 300_000L
        const val LOAD_FACTOR = 0.75f
    }
}
