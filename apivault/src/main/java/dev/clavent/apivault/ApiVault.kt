package dev.clavent.apivault

import dev.clavent.settings.ProviderSecrets
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** ADR-0067 §1: the persisted last-outcome marker for a service. */
enum class ApiStatus { OK, AUTH_FAILED, RATE_LIMITED, CREDITS_EXHAUSTED }

/** A snapshot of one service's usage counters (ADR-0067 §4), read from the `api_usage` prefs. */
data class UsageSnapshot(
    val day: String? = null,
    val dailyCount: Int = 0,
    val dailyLimit: Int? = null,
    val creditsRemaining: Int? = null,
    val status: ApiStatus? = null,
    val retryAfterRemainingMs: Long = 0L,
    val lastCallAtMs: Long? = null,
)

/** Read side of the vault (ADR-0067 §3), plus the usage snapshot the screens and tools display. */
interface ApiVault {
    fun services(): List<ServiceDefinition>

    fun service(id: String): ServiceDefinition?

    fun keyPresent(id: String): Boolean

    fun creditsRemaining(id: String): Int?

    fun usage(id: String): UsageSnapshot
}

/**
 * SharedPreferences-backed vault (ADR-0067 §1): definitions in `api_services` as
 * `service.<id>` JSON (no key field exists), counters in `api_usage`, pending agent proposals
 * in `api_pending`, and the keys themselves only in SecretStore as `api_key.<id>`.
 *
 * Stored definitions are parsed strictly on read; semantic re-validation happens in the
 * executor, so a tampered stored definition is refused there instead of looking absent.
 */
class PrefsApiVault(
    private val secrets: ProviderSecrets,
    servicesStore: KeyValueStore,
    usageStore: KeyValueStore,
    pendingStore: KeyValueStore,
    private val clock: () -> Long = { System.currentTimeMillis() },
    zoneId: ZoneId = ZoneId.systemDefault(),
) : ApiVault {
    internal val activeDefinitions = StoredServiceDefinitions(servicesStore)
    internal val pendingProposals = PendingProposals(StoredServiceDefinitions(pendingStore), activeDefinitions)
    internal val usageCounters = ApiUsageCounters(usageStore, clock, zoneId)

    fun nowMs(): Long = clock()

    @Synchronized
    override fun services(): List<ServiceDefinition> = activeDefinitions.list()

    @Synchronized
    override fun service(id: String): ServiceDefinition? = activeDefinitions.get(id)

    @Synchronized
    override fun keyPresent(id: String): Boolean = !keyValue(id).isNullOrBlank()

    @Synchronized
    override fun creditsRemaining(id: String): Int? = usageCounters.creditsRemaining(id)

    @Synchronized
    override fun usage(id: String): UsageSnapshot = usageCounters.snapshot(id, service(id)?.limits?.dailyRequests)

    /** Executor-only: the stored key value. Tools and UI never call this. */
    @Synchronized
    fun keyValue(id: String): String? = secrets.get(ProviderSecrets.API_KEY_PREFIX + id)?.takeIf { it.isNotBlank() }

    @Synchronized
    fun setKey(
        id: String,
        value: String?,
    ) {
        secrets.put(ProviderSecrets.API_KEY_PREFIX + id, value)
    }

    @Synchronized
    fun saveService(def: ServiceDefinition): Result<Unit> {
        val normalized = ServiceDefinitions.validate(def).getOrNull()
        val previous = normalized?.let { activeDefinitions.get(it.id) }
        val stored = activeDefinitions.putValidated(def)
        // V-1 defence in depth: a changed address or auth placement clears the stored key.
        if (stored.isSuccess && normalized != null && previous != null) {
            val movedKey = previous.baseUrl != normalized.baseUrl || previous.auth != normalized.auth
            if (movedKey) secrets.put(ProviderSecrets.API_KEY_PREFIX + def.id, null)
        }
        return stored
    }

    /** Deletes the definition, its pending proposal, its key and its counters (ADR-0067 §6). */
    @Synchronized
    fun deleteService(id: String) {
        activeDefinitions.remove(id)
        pendingProposals.remove(id)
        secrets.put(ProviderSecrets.API_KEY_PREFIX + id, null)
        usageCounters.delete(id)
    }

    companion object {
        const val SERVICES_PREFS = "api_services"
        const val USAGE_PREFS = "api_usage"
        const val PENDING_PREFS = "api_pending"
    }
}

/** One prefs file of `service.<id>` JSON entries (active definitions or pending proposals). */
internal class StoredServiceDefinitions(private val store: KeyValueStore) {
    @Synchronized
    fun get(id: String): ServiceDefinition? {
        val json = store.get(SERVICE_PREFIX + id) ?: return null
        return runCatching { ServiceDefinitions.strictJson.decodeFromString<ServiceDefinition>(json) }.getOrNull()
    }

    @Synchronized
    fun list(): List<ServiceDefinition> =
        store.keys()
            .filter { it.startsWith(SERVICE_PREFIX) }
            .mapNotNull { get(it.removePrefix(SERVICE_PREFIX)) }
            .sortedBy { it.id }

    @Synchronized
    fun putValidated(def: ServiceDefinition): Result<Unit> =
        ServiceDefinitions.validate(def).map { normalized ->
            store.put(SERVICE_PREFIX + normalized.id, ServiceDefinitions.encode(normalized))
        }

    @Synchronized
    fun remove(id: String) {
        store.remove(SERVICE_PREFIX + id)
    }

    private companion object {
        const val SERVICE_PREFIX = "service."
    }
}

/**
 * Agent proposals (ADR-0067 §6): stored pending only. Approval copies the definition into the
 * active store; the key entry and the final limits stay the user's Settings-side decision.
 */
internal class PendingProposals(
    private val pending: StoredServiceDefinitions,
    private val active: StoredServiceDefinitions,
) {
    @Synchronized
    fun propose(def: ServiceDefinition): Result<Unit> =
        when {
            BuiltInServices.definitions().any { it.id == def.id } ->
                Result.failure(
                    IllegalArgumentException("this id belongs to a built-in service; pick a new id"),
                )
            active.get(def.id) != null ->
                Result.failure(
                    IllegalArgumentException("a service with this id already exists; pick a new id"),
                )
            else -> pending.putValidated(def)
        }

    @Synchronized
    fun pending(id: String): ServiceDefinition? = pending.get(id)

    @Synchronized
    fun list(): List<ServiceDefinition> = pending.list()

    // Defence in depth (V-1): this unedited approval must never overwrite an active service;
    // the user-edited path goes through approvePending/saveService, which clears the key.
    @Synchronized
    fun approve(id: String): Boolean {
        val def = pending.get(id)
        val stored = def != null && active.get(id) == null && active.putValidated(def).isSuccess
        if (stored) pending.remove(id)
        return stored
    }

    @Synchronized
    fun reject(id: String): Boolean {
        val existed = pending.get(id) != null
        pending.remove(id)
        return existed
    }

    @Synchronized
    fun remove(id: String) {
        pending.remove(id)
    }
}

/**
 * The `api_usage` counters and the §4 gates: `day.<id>`, `count.<id>`, `credits.<id>`,
 * `retry_after.<id>`, `status.<id>` — plus `last.<id>` so the minimum interval survives a
 * process restart (implementation note in ADR-0067).
 */
internal class ApiUsageCounters(
    private val usageStore: KeyValueStore,
    private val clock: () -> Long,
    private val zoneId: ZoneId,
) {
    @Synchronized
    fun snapshot(
        id: String,
        dailyLimit: Int?,
    ): UsageSnapshot {
        val day = ensureDay(id)
        val retryAfterAt = usageStore.get(RETRY_AFTER_PREFIX + id)?.toLongOrNull()
        return UsageSnapshot(
            day = day,
            dailyCount = usageStore.get(COUNT_PREFIX + id)?.toIntOrNull() ?: 0,
            dailyLimit = dailyLimit,
            creditsRemaining = creditsRemaining(id),
            status =
                usageStore.get(STATUS_PREFIX + id)?.let { stored ->
                    runCatching { ApiStatus.valueOf(stored) }.getOrNull()
                },
            retryAfterRemainingMs = retryAfterAt?.let { (it - clock()).coerceAtLeast(0L) } ?: 0L,
            lastCallAtMs = usageStore.get(LAST_PREFIX + id)?.toLongOrNull(),
        )
    }

    @Synchronized
    fun creditsRemaining(id: String): Int? = usageStore.get(CREDITS_PREFIX + id)?.toIntOrNull()

    /**
     * The §4 gates, evaluated before any external request: exhausted credits, an outstanding
     * Retry-After, the daily cap and the minimum interval. Null means the call may proceed.
     */
    @Synchronized
    fun checkCallAllowed(def: ServiceDefinition): ApiException? {
        val snapshot = snapshot(def.id, def.limits.dailyRequests)
        val tooSoon = tooSoonRemainingMs(snapshot, def.limits.minIntervalMs)
        return when {
            snapshot.creditsRemaining == 0 ->
                ApiException(
                    ApiErrorKind.CREDITS_EXHAUSTED,
                    "credits are exhausted for this service; the user must top up in Settings",
                )
            snapshot.retryAfterRemainingMs > 0L ->
                ApiException(
                    ApiErrorKind.RATE_LIMITED,
                    "rate limited by the provider",
                    retryAfterMs = snapshot.retryAfterRemainingMs,
                )
            snapshot.dailyCount >= def.limits.dailyRequests ->
                ApiException(ApiErrorKind.DAILY_LIMIT, "the daily request limit for this service is reached")
            tooSoon > 0L ->
                ApiException(
                    ApiErrorKind.TOO_SOON,
                    "calls to this service must be spaced out",
                    retryAfterMs = tooSoon,
                )
            else -> null
        }
    }

    /**
     * Atomic reservation (V-5): the §4 gate check and the counter increment happen under one
     * hold of this monitor, so two concurrent calls can no longer both spend the last daily
     * slot or both pass the minimum interval. Null means this external request was counted
     * (errors included) and may proceed to the transport.
     */
    @Synchronized
    fun tryReserveCall(def: ServiceDefinition): ApiException? {
        val denied = checkCallAllowed(def)
        if (denied == null) {
            ensureDay(def.id)
            val count = usageStore.get(COUNT_PREFIX + def.id)?.toIntOrNull() ?: 0
            usageStore.put(COUNT_PREFIX + def.id, (count + 1).toString())
            usageStore.put(LAST_PREFIX + def.id, clock().toString())
        }
        return denied
    }

    @Synchronized
    fun recordCredits(
        id: String,
        credits: Int,
    ) {
        usageStore.put(CREDITS_PREFIX + id, credits.toString())
        if (credits == 0) usageStore.put(STATUS_PREFIX + id, ApiStatus.CREDITS_EXHAUSTED.name)
    }

    @Synchronized
    fun recordStatus(
        id: String,
        status: ApiStatus,
    ) {
        usageStore.put(STATUS_PREFIX + id, status.name)
    }

    @Synchronized
    fun recordRetryAfter(
        id: String,
        retryAfterMs: Long,
    ) {
        usageStore.put(RETRY_AFTER_PREFIX + id, (clock() + retryAfterMs).toString())
    }

    @Synchronized
    fun delete(id: String) {
        USAGE_PREFIXES.forEach { prefix -> usageStore.remove(prefix + id) }
    }

    private fun tooSoonRemainingMs(
        snapshot: UsageSnapshot,
        minIntervalMs: Long,
    ): Long {
        val last = snapshot.lastCallAtMs
        return when {
            last == null || minIntervalMs <= 0L -> 0L
            else -> (last + minIntervalMs - clock()).coerceAtLeast(0L)
        }
    }

    private fun ensureDay(id: String): String {
        val today = LocalDate.ofInstant(Instant.ofEpochMilli(clock()), zoneId).toString()
        if (usageStore.get(DAY_PREFIX + id) != today) {
            usageStore.put(DAY_PREFIX + id, today)
            usageStore.put(COUNT_PREFIX + id, "0")
        }
        return today
    }

    private companion object {
        const val DAY_PREFIX = "day."
        const val COUNT_PREFIX = "count."
        const val CREDITS_PREFIX = "credits."
        const val RETRY_AFTER_PREFIX = "retry_after."
        const val STATUS_PREFIX = "status."
        const val LAST_PREFIX = "last."

        val USAGE_PREFIXES =
            listOf(DAY_PREFIX, COUNT_PREFIX, CREDITS_PREFIX, RETRY_AFTER_PREFIX, STATUS_PREFIX, LAST_PREFIX)
    }
}

/**
 * UI-facing reads (ADR-0067 §10): the Settings screens must never hold the key value itself, so
 * the only key-derived fact exposed to them is the last four characters — and only when the key
 * is longer than that, so a short key is never shown in full.
 */
private const val KEY_SUFFIX_LENGTH = 4

fun PrefsApiVault.keySuffix(id: String): String? {
    val key = keyValue(id) ?: return null
    return if (key.length > KEY_SUFFIX_LENGTH) key.takeLast(KEY_SUFFIX_LENGTH) else null
}

/** The agent's pending proposals, for the Settings review screen (ADR-0067 §6/§10). */
fun PrefsApiVault.pendingServices(): List<ServiceDefinition> = pendingProposals.list()

/** One pending proposal by id, or null when there is none. */
fun PrefsApiVault.pendingService(id: String): ServiceDefinition? = pendingProposals.pending(id)

/** Drops a pending proposal without activating it; true when a proposal existed. */
fun PrefsApiVault.rejectPending(id: String): Boolean = pendingProposals.reject(id)

/**
 * Approves a pending proposal with the user's final (possibly edited) definition: the daily
 * limit and the other fields the review screen edited are the user's, per ADR-0067 §4/§6.
 * The proposal is removed only after the active definition stores successfully. Saving goes
 * through [PrefsApiVault.saveService], so an address or auth change clears the stored key (V-1).
 */
fun PrefsApiVault.approvePending(
    id: String,
    def: ServiceDefinition,
): Result<Unit> =
    synchronized(this) {
        when {
            def.id != id ->
                Result.failure(IllegalArgumentException("edited definition id does not match the proposal"))
            pendingProposals.pending(id) == null ->
                Result.failure(IllegalArgumentException("unknown pending proposal"))
            else -> saveService(def).onSuccess { pendingProposals.remove(id) }
        }
    }
