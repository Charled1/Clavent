package dev.clavent.policy

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * ADR-0064: the on-device grant book. HOUR and ALWAYS grants persist as JSON in a private file and
 * survive reboots and the full-approval toggle; TASK grants stay in memory.
 *
 * The file is written synchronously (temp + rename) on every mutation and re-read on [refresh]:
 * the previous SharedPreferences `apply()` could lose a grant to process death before its async
 * flush landed, and a long-lived process never re-read another process's prefs cache — either way
 * a live grant answered calls while the settings list said "no active permissions". A legacy
 * prefs copy is migrated to the file on first read.
 */
class ApprovalGrantsStore private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val storageFile = File(appContext.filesDir, FILE_NAME)
    private val legacyPrefs = appContext.getSharedPreferences("approval_grants", Context.MODE_PRIVATE)

    @Volatile var audit: (String) -> Unit = {}

    private val _actives = MutableStateFlow<List<GrantRecord>>(emptyList())

    /** Latest records whose persist failed (G-1); retried on [refresh] so a revoke heals on disk. */
    @Volatile private var pendingPersist: List<GrantRecord>? = null

    var grants: ApprovalGrants = restoredBook(ApprovalGrants.decodePersisted(readPersisted()))
        private set

    /** Stitch 38: the remembered mini-app tools ("always allow" on a mini-app card), persisted beside the grants. */
    var miniGrants: MiniAppGrants = restoredMiniBook(MiniAppGrants.decode(readMiniPersisted()))
        private set

    private val _miniActives = MutableStateFlow<List<MiniGrant>>(emptyList())

    /** Live remembered mini-app tools for the settings list; refreshed on every mutation and revoke. */
    val miniActives: StateFlow<List<MiniGrant>> = _miniActives

    init {
        _actives.value = grants.live()
        _miniActives.value = miniGrants.live()
    }

    /** Live grants for the settings list and the composer chip; refreshed on every mutation and revoke. */
    val actives: StateFlow<List<GrantRecord>> = _actives

    /**
     * Re-reads storage so grants persisted by another process (or before a restart) are listed:
     * the book is swapped for one restored from the merged grants when storage has moved on.
     * Revoked/expired ids stay tombstoned across the swap (G-1), so a stale snapshot or a
     * failed revoke persist can never resurrect them.
     */
    fun refresh() {
        // Retry a failed persist first: the in-memory book (revocations included) is the truth,
        // so the file heals before it is re-read below instead of resurrecting what it still holds.
        pendingPersist?.let { persist(it) }
        val revokedIds = grants.revokedIds
        val current = grants.live()
        val persisted = ApprovalGrants.decodePersisted(readPersisted())
        val merged = ApprovalGrants.mergedGrants(current, persisted, revokedIds)
        if (merged.toSet() != current.toSet()) grants = restoredBook(merged, revokedIds)
        val live = grants.live()
        _actives.value = live
        val persistedMini = MiniAppGrants.decode(readMiniPersisted())
        if (persistedMini.toSet() != miniGrants.live().toSet()) miniGrants = restoredMiniBook(persistedMini)
        _miniActives.value = miniGrants.live()
        // A stale snapshot written by another process before our revoke landed still carries the
        // tombstoned grant (filtered from the merge above): rewrite the merged book over it.
        if (persisted.any { it.id in revokedIds }) persist(live)
    }

    fun revoke(id: String) {
        grants.revoke(id)
        _actives.value = grants.live()
    }

    fun revokeAll() {
        grants.revokeAll()
        _actives.value = emptyList()
        miniGrants.revokeAll()
        _miniActives.value = emptyList()
    }

    fun revokeMini(
        appId: String,
        tool: String,
    ) {
        miniGrants.revoke(appId, tool)
        _miniActives.value = miniGrants.live()
    }

    private fun restoredBook(
        restored: List<GrantRecord>,
        revokedIds: Set<String> = emptySet(),
    ): ApprovalGrants =
        ApprovalGrants(
            wall = { System.currentTimeMillis() },
            elapsed = { SystemClock.elapsedRealtime() },
            audit = { line -> audit(line) },
            onChange = { records ->
                _actives.value = records
                persist(records)
            },
            restored = restored,
            restoredRevocations = revokedIds,
        )

    /** The persisted JSON: the grants file, or the legacy prefs copy migrated into it on first read. */
    private fun readPersisted(): String =
        if (storageFile.isFile) {
            runCatching { storageFile.readText() }.getOrDefault("")
        } else {
            val legacy = legacyPrefs.getString(KEY, null)
            if (legacy == null) {
                ""
            } else {
                runCatching { writeNamed(FILE_NAME, legacy) }.onSuccess { legacyPrefs.edit().remove(KEY).commit() }
                legacy
            }
        }

    private fun persist(records: List<GrantRecord>) {
        val encoded = ApprovalGrants.encodePersisted(records)
        runCatching { writeNamed(FILE_NAME, encoded) }
            .onSuccess { pendingPersist = null }
            .onFailure {
                // Fail closed (G-1): the in-memory state stands (a revoke stays revoked via its
                // tombstone) and the write is retried on the next refresh or mutation.
                pendingPersist = records
                audit("grant persist failed: ${it.javaClass.simpleName}")
            }
    }

    private fun restoredMiniBook(restored: List<MiniGrant>): MiniAppGrants =
        MiniAppGrants(
            onChange = { records ->
                _miniActives.value = records
                runCatching { writeNamed(MINI_FILE_NAME, MiniAppGrants.encode(records)) }
                    .onFailure { audit("mini grant persist failed: ${it.javaClass.simpleName}") }
            },
            restored = restored,
        )

    /** The remembered mini-app tools JSON; absent or unreadable reads as empty (fail closed). */
    private fun readMiniPersisted(): String {
        val file = File(appContext.filesDir, MINI_FILE_NAME)
        return if (file.isFile) runCatching { file.readText() }.getOrDefault("") else ""
    }

    /** Synchronous temp-file + rename: a grant is durable before the card that created it resolves. */
    private fun writeNamed(
        fileName: String,
        content: String,
    ) {
        val target = File(appContext.filesDir, fileName)
        val tmp = File(appContext.filesDir, "$fileName.tmp")
        tmp.writeText(content)
        if (!tmp.renameTo(target)) {
            target.delete()
            check(tmp.renameTo(target)) { "grant storage rename failed" }
        }
    }

    companion object {
        private const val KEY = "grants"
        private const val FILE_NAME = "approval_grants.json"
        private const val MINI_FILE_NAME = "miniapp_grants.json"

        @Volatile private var instance: ApprovalGrantsStore? = null

        fun shared(context: Context): ApprovalGrantsStore =
            instance ?: synchronized(this) {
                instance ?: ApprovalGrantsStore(context.applicationContext).also { instance = it }
            }
    }
}
