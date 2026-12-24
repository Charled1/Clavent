package dev.clavent.apivault

import dev.clavent.settings.ProviderSecrets
import java.net.InetAddress
import java.time.Instant
import java.time.ZoneId

internal const val HTTP_OK = 200
internal const val HTTP_CREATED = 201
internal const val HTTP_MOVED = 302
internal const val HTTP_UNAUTHORIZED = 401
internal const val HTTP_PAYMENT = 402
internal const val HTTP_NOT_FOUND = 404
internal const val HTTP_SERVER = 500
internal const val HTTP_TOO_MANY = 429

/** Obviously synthetic sentinel used only to prove redaction; never a real credential. */
internal const val SENTINEL = "SENTINEL-VALUE-42"

internal val START_MS: Long = Instant.parse("2026-12-13T10:00:00Z").toEpochMilli()

internal class FakeSecrets : ProviderSecrets {
    val values = mutableMapOf<String, String>()

    override fun get(name: String): String? = values[name]

    override fun put(
        name: String,
        value: String?,
    ) {
        if (value == null) values.remove(name) else values[name] = value
    }

    override fun has(name: String): Boolean = name in values
}

internal class MapStore : KeyValueStore {
    val map = mutableMapOf<String, String>()

    override fun get(key: String): String? = map[key]

    override fun put(
        key: String,
        value: String?,
    ) {
        if (value == null) map.remove(key) else map[key] = value
    }

    override fun remove(key: String) {
        map.remove(key)
    }

    override fun keys(): Set<String> = map.keys.toSet()
}

internal class FakeTransport(
    var respond: (ApiRequest) -> ApiHttpResponse,
) : ApiTransport {
    val requests = mutableListOf<ApiRequest>()

    override suspend fun send(request: ApiRequest): ApiHttpResponse {
        requests += request
        return respond(request)
    }
}

internal class FakeClock(var nowMs: Long) {
    fun now(): Long = nowMs

    fun advance(ms: Long) {
        nowMs += ms
    }
}

internal fun ipv4(
    a: Int,
    b: Int,
    c: Int,
    d: Int,
): InetAddress = InetAddress.getByAddress(byteArrayOf(a.toByte(), b.toByte(), c.toByte(), d.toByte()))

internal fun ipv6(vararg bytes: Int): InetAddress {
    return InetAddress.getByAddress(ByteArray(bytes.size) { bytes[it].toByte() })
}

internal fun publicResolver(): HostResolver = HostResolver { ipv4(93, 184, 216, 34).let { listOf(it) } }

internal val JSON_HEADERS: Map<String, String> = mapOf("content-type" to "application/json; charset=utf-8")

internal const val WEATHER_JSON =
    """{"schema":1,"id":"acme-weather","name":"Acme Weather",""" +
        """"baseUrl":"https://api.acme.example/v2","auth":{"type":"header","name":"X-Api-Key"},""" +
        """"endpoints":[{"name":"forecast","method":"GET","path":"/forecast/{city}","query":["days"],""" +
        """"params":{"city":{"type":"string","pattern":"^[A-Za-z ]{1,40}$"},""" +
        """"days":{"type":"integer","min":1,"max":7}}}],""" +
        """"response":{"success":"ok","data":"result"},"limits":{"dailyRequests":50,"minIntervalMs":1000}}"""

internal const val NEWS_JSON =
    """{"schema":1,"id":"acme-news","name":"Acme News",""" +
        """"baseUrl":"https://api.acme.example/v1","auth":{"type":"query","name":"api_key"},""" +
        """"endpoints":[{"name":"top","method":"GET","path":"/top","query":["lang"],""" +
        """"params":{"lang":{"type":"enum","values":["tr","en"]}}}],""" +
        """"response":{"success":"ok"},"limits":{"dailyRequests":10,"minIntervalMs":0}}"""

internal const val KEYLESS_JSON =
    """{"schema":1,"id":"acme-scores","name":"Acme Scores",""" +
        """"baseUrl":"https://api.acme-scores.example/v1","auth":{"type":"none"},""" +
        """"endpoints":[{"name":"top","method":"GET","path":"/top","query":["lang"],""" +
        """"params":{"lang":{"type":"enum","values":["tr","en"]}}}],""" +
        """"limits":{"dailyRequests":10,"minIntervalMs":0}}"""

/** A price page that answers questions by POST only (ADR-0107). */
internal const val ASK_JSON =
    """{"schema":1,"id":"acme-funds","name":"Acme Funds",""" +
        """"baseUrl":"https://www.acme-funds.example/api","auth":{"type":"none"},""" +
        """"endpoints":[{"name":"prices","method":"POST","path":"/prices","body":["code","lang","period"],""" +
        """"params":{"code":{"type":"string","pattern":"^[A-Z0-9]{2,6}$"},"lang":{"type":"enum","values":["TR"]},""" +
        """"period":{"type":"integer","min":1,"max":60}}}],""" +
        """"limits":{"dailyRequests":10,"minIntervalMs":0}}"""

internal class Harness(
    respond: (ApiRequest) -> ApiHttpResponse =
        { ApiHttpResponse(HTTP_OK, JSON_HEADERS, """{"ok":true,"result":[1]}""") },
) {
    val secrets = FakeSecrets()
    val services = MapStore()
    val usage = MapStore()
    val pending = MapStore()
    val clock = FakeClock(START_MS)
    val vault = PrefsApiVault(secrets, services, usage, pending, clock::now, ZoneId.of("UTC"))
    val transport = FakeTransport(respond)
    val auditLines = mutableListOf<String>()

    fun executor(resolver: HostResolver = publicResolver()): DefaultApiExecutor =
        DefaultApiExecutor(vault, transport, resolver, auditLines::add)

    fun installWeather(): ServiceDefinition {
        val def = ServiceDefinitions.parse(WEATHER_JSON).getOrThrow()
        check(vault.saveService(def).isSuccess)
        secrets.put(ProviderSecrets.API_KEY_PREFIX + def.id, SENTINEL)
        return def
    }

    fun installAsk(definition: String = ASK_JSON): ServiceDefinition {
        val def = ServiceDefinitions.parse(definition).getOrThrow()
        check(vault.saveService(def).isSuccess)
        return def
    }

    fun installKeyless(): ServiceDefinition {
        val def = ServiceDefinitions.parse(KEYLESS_JSON).getOrThrow()
        check(vault.saveService(def).isSuccess)
        return def
    }

    fun installNews(): ServiceDefinition {
        val def = ServiceDefinitions.parse(NEWS_JSON).getOrThrow()
        check(vault.saveService(def).isSuccess)
        secrets.put(ProviderSecrets.API_KEY_PREFIX + def.id, SENTINEL)
        return def
    }
}
