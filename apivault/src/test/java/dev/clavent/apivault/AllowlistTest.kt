package dev.clavent.apivault

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException

class AllowlistTest {
    private fun callWith(
        harness: Harness,
        resolver: HostResolver,
    ): Result<ApiResponse> =
        runBlocking {
            harness.executor(resolver).call("acme-weather", "forecast", mapOf("city" to "Ankara", "days" to "1"))
        }

    private fun kindOf(result: Result<ApiResponse>): ApiErrorKind = (result.exceptionOrNull() as ApiException).kind

    @Test fun everyNonPublicAddressFamilyIsRefused() {
        val cases: List<Pair<String, InetAddress>> =
            listOf(
                "loopback v4" to ipv4(127, 0, 0, 1),
                "unspecified v4" to ipv4(0, 0, 0, 0),
                "private 10/8" to ipv4(10, 4, 5, 6),
                "private 172.16/12" to ipv4(172, 20, 0, 9),
                "private 192.168/16" to ipv4(192, 168, 1, 20),
                "link-local metadata" to ipv4(169, 254, 169, 254),
                "cgnat" to ipv4(100, 64, 0, 1),
                "documentation" to ipv4(192, 0, 2, 77),
                "loopback v6" to ipv6(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1),
                "ula fc00" to ipv6(0xFC, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1),
                "link-local fe80" to ipv6(0xFE, 0x80, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1),
                "multicast v4" to ipv4(224, 0, 0, 1),
            )
        for ((label, address) in cases) {
            val harness = Harness()
            harness.installWeather()
            val result = callWith(harness, HostResolver { listOf(address) })
            assertEquals(label, ApiErrorKind.REFUSED, kindOf(result))
            assertTrue(label, harness.transport.requests.isEmpty())
        }
    }

    @Test fun onePrivateAddressAmongPublicOnesPoisonsTheCall() {
        val harness = Harness()
        harness.installWeather()
        val resolver = HostResolver { listOf(ipv4(93, 184, 216, 34), ipv4(10, 0, 0, 8)) }
        assertEquals(ApiErrorKind.REFUSED, kindOf(callWith(harness, resolver)))
        assertTrue(harness.transport.requests.isEmpty())
    }

    @Test fun embeddedIpv4FormsAreJudgedByTheEmbeddedAddress() {
        val zeros12 = List(12) { 0 }
        val cases =
            listOf(
                "nat64 private" to (ipv6(0x00, 0x64, 0xFF, 0x9B, 0, 0, 0, 0, 0, 0, 0, 0, 10, 0, 0, 1) to false),
                "nat64 public" to (ipv6(0x00, 0x64, 0xFF, 0x9B, 0, 0, 0, 0, 0, 0, 0, 0, 93, 184, 216, 34) to true),
                "6to4 private" to (ipv6(0x20, 0x02, 192, 168, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1) to false),
                "6to4 public" to (ipv6(0x20, 0x02, 93, 184, 216, 34, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1) to true),
                "teredo refused outright" to
                    (ipv6(0x20, 0x01, 0, 0, 93, 184, 216, 34, 0, 0, 0, 0, 0, 0, 0, 1) to false),
                "ipv4-compatible private" to (ipv6(*(zeros12 + listOf(172, 16, 0, 1)).toIntArray()) to false),
                "ipv4-compatible public" to (ipv6(*(zeros12 + listOf(93, 184, 216, 34)).toIntArray()) to true),
                "v4-mapped private" to
                    (ipv6(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xFF, 0xFF, 100, 64, 0, 1) to false),
                "v4-mapped public" to
                    (ipv6(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xFF, 0xFF, 93, 184, 216, 34) to true),
            )
        for ((label, case) in cases) {
            val (address, shouldPass) = case
            val harness = Harness()
            harness.installWeather()
            val result = callWith(harness, HostResolver { listOf(address) })
            if (shouldPass) {
                assertTrue(label, result.isSuccess)
            } else {
                assertFalse(label, result.isSuccess)
                assertEquals(label, ApiErrorKind.REFUSED, kindOf(result))
                assertTrue(label, harness.transport.requests.isEmpty())
            }
        }
    }

    @Test fun embeddedFormsAreJudgedByEmbeddedV4InEveryRange() {
        val zeros12 = List(12) { 0 }
        val cases =
            listOf(
                "mapped loopback" to (ipv6(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xFF, 0xFF, 127, 0, 0, 1) to false),
                "mapped link-local" to
                    (ipv6(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xFF, 0xFF, 169, 254, 169, 254) to false),
                "mapped multicast" to
                    (ipv6(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xFF, 0xFF, 224, 0, 0, 1) to false),
                "compatible loopback" to (ipv6(*(zeros12 + listOf(127, 0, 0, 1)).toIntArray()) to false),
                "compatible link-local" to (ipv6(*(zeros12 + listOf(169, 254, 0, 1)).toIntArray()) to false),
                "compatible multicast" to (ipv6(*(zeros12 + listOf(224, 0, 0, 1)).toIntArray()) to false),
                "nat64 loopback" to
                    (ipv6(0x00, 0x64, 0xFF, 0x9B, 0, 0, 0, 0, 0, 0, 0, 0, 127, 0, 0, 1) to false),
                "nat64 metadata" to
                    (ipv6(0x00, 0x64, 0xFF, 0x9B, 0, 0, 0, 0, 0, 0, 0, 0, 169, 254, 169, 254) to false),
                "siit loopback" to (ipv6(0, 0, 0, 0, 0, 0, 0, 0, 0xFF, 0xFF, 0, 0, 127, 0, 0, 1) to false),
                "siit private" to (ipv6(0, 0, 0, 0, 0, 0, 0, 0, 0xFF, 0xFF, 0, 0, 10, 0, 0, 1) to false),
                "siit public" to (ipv6(0, 0, 0, 0, 0, 0, 0, 0, 0xFF, 0xFF, 0, 0, 93, 184, 216, 34) to true),
                "nat64 local /96 metadata" to
                    (ipv6(0x00, 0x64, 0xFF, 0x9B, 0, 1, 0, 0, 0, 0, 0, 0, 169, 254, 169, 254) to false),
                "nat64 local /96 public" to
                    (ipv6(0x00, 0x64, 0xFF, 0x9B, 0, 1, 0, 0, 0, 0, 0, 0, 93, 184, 216, 34) to true),
                "nat64 local /48 private" to
                    (ipv6(0x00, 0x64, 0xFF, 0x9B, 0, 1, 10, 0, 0, 0, 1, 0, 0, 0, 0, 0) to false),
                "nat64 local /48 loopback" to
                    (ipv6(0x00, 0x64, 0xFF, 0x9B, 0, 1, 127, 0, 0, 0, 1, 0, 0, 0, 0, 0) to false),
                "nat64 local /56 cgnat" to
                    (ipv6(0x00, 0x64, 0xFF, 0x9B, 0, 1, 0, 100, 0, 64, 0, 1, 0, 0, 0, 0) to false),
                "nat64 local /64 link-local" to
                    (ipv6(0x00, 0x64, 0xFF, 0x9B, 0, 1, 0, 0, 0, 169, 254, 169, 254, 0, 0, 0) to false),
                "nat64 local /64 public" to
                    (ipv6(0x00, 0x64, 0xFF, 0x9B, 0, 1, 0, 0, 0, 93, 184, 216, 34, 0, 0, 0) to true),
                "6to4 loopback" to (ipv6(0x20, 0x02, 127, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1) to false),
                "ordinary global v6" to
                    (ipv6(0x26, 0x06, 0x47, 0x00, 0x47, 0x00, 0, 0, 0, 0, 0, 0, 0, 0, 0x11, 0x11) to true),
            )
        for ((label, case) in cases) {
            val (address, shouldPass) = case
            val harness = Harness()
            harness.installWeather()
            val result = callWith(harness, HostResolver { listOf(address) })
            if (shouldPass) {
                assertTrue(label, result.isSuccess)
            } else {
                assertFalse(label, result.isSuccess)
                assertEquals(label, ApiErrorKind.REFUSED, kindOf(result))
                assertTrue(label, harness.transport.requests.isEmpty())
            }
        }
    }

    @Test fun publicAddressIsAllowedAndResolutionHappensPerCall() {
        val harness = Harness()
        harness.installWeather()
        val hosts = mutableListOf<String>()
        val resolver =
            HostResolver { host ->
                hosts += host
                listOf(ipv4(93, 184, 216, 34))
            }
        harness.clock.advance(2_000L)
        assertTrue(callWith(harness, resolver).isSuccess)
        harness.clock.advance(2_000L)
        assertTrue(callWith(harness, resolver).isSuccess)
        assertEquals(listOf("api.acme.example", "api.acme.example"), hosts)
    }

    @Test fun resolverFailureIsUnavailable() {
        val harness = Harness()
        harness.installWeather()
        val throwing = HostResolver { throw UnknownHostException("dns") }
        assertEquals(ApiErrorKind.UNAVAILABLE, kindOf(callWith(harness, throwing)))
        val empty = HostResolver { emptyList() }
        assertEquals(ApiErrorKind.UNAVAILABLE, kindOf(callWith(harness, empty)))
        assertTrue(harness.transport.requests.isEmpty())
    }

    @Test fun httpAndIpLiteralStoredDefinitionsAreRefusedByExecutor() {
        val harness = Harness()
        harness.installWeather()
        val httpJson = WEATHER_JSON.replace("https://api.acme.example", "http://api.acme.example")
        harness.services.put("service.acme-weather", httpJson)
        assertEquals(ApiErrorKind.REFUSED, kindOf(callWith(harness, publicResolver())))
        val ipJson = WEATHER_JSON.replace("https://api.acme.example", "https://93.184.216.34")
        harness.services.put("service.acme-weather", ipJson)
        assertEquals(ApiErrorKind.REFUSED, kindOf(callWith(harness, publicResolver())))
        assertTrue(harness.transport.requests.isEmpty())
    }

    @Test fun redirectIsRefusedAndNotFollowed() {
        val harness =
            Harness {
                ApiHttpResponse(HTTP_MOVED, mapOf("location" to "https://93.184.216.34/elsewhere"), "")
            }
        harness.installWeather()
        assertEquals(ApiErrorKind.REFUSED, kindOf(callWith(harness, publicResolver())))
        assertEquals(1, harness.transport.requests.size)
    }
}
