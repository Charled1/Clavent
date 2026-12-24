package dev.clavent.apivault

import java.net.InetAddress

/**
 * ADR-0067 §3: every address a service host resolves to must be a public unicast address.
 * Loopback, private, link-local (incl. the cloud metadata address), CGNAT, documentation,
 * benchmarking and reserved ranges are refused, for IPv4 and IPv6 alike (incl. v4-mapped v6).
 */
internal object PublicAddresses {
    private const val BYTE_MASK = 0xFF
    private const val IPV4_LENGTH = 4
    private const val IPV6_LENGTH = 16
    private const val PRIVATE_10_FIRST_OCTET = 10
    private const val PRIVATE_172_FIRST_OCTET = 172
    private const val PRIVATE_172_SECOND_MIN = 16
    private const val PRIVATE_172_SECOND_MAX = 31
    private const val PRIVATE_192_FIRST_OCTET = 192
    private const val PRIVATE_192_SECOND_OCTET = 168
    private const val CGNAT_FIRST_OCTET = 100
    private const val CGNAT_SECOND_MIN = 64
    private const val CGNAT_SECOND_MAX = 127
    private const val NETWORK_FIRST_OCTET = 192
    private const val BENCHMARK_FIRST_OCTET = 198
    private const val BENCHMARK_SECOND_MIN = 18
    private const val BENCHMARK_SECOND_MAX = 19
    private const val DOC2_SECOND_OCTET = 51
    private const val DOC2_THIRD_OCTET = 100
    private const val DOC3_FIRST_OCTET = 203
    private const val DOC3_THIRD_OCTET = 113
    private const val LOOPBACK_FIRST_OCTET = 127
    private const val LINK_LOCAL_V4_FIRST_OCTET = 169
    private const val LINK_LOCAL_V4_SECOND_OCTET = 254
    private const val MULTICAST_V4_FIRST_MIN = 224
    private const val MULTICAST_V4_FIRST_MAX = 239
    private const val RESERVED_FIRST_MIN = 240
    private const val ULA_FIRST_MIN = 0xFC
    private const val ULA_FIRST_MAX = 0xFD
    private const val LINK_LOCAL_FIRST = 0xFE
    private const val LINK_LOCAL_SECOND_MASK = 0xC0
    private const val LINK_LOCAL_SECOND_VALUE = 0x80
    private const val MULTICAST_FIRST = 0xFF
    private const val DOC_V6_FIRST = 0x20
    private const val DOC_V6_SECOND = 0x01
    private const val DOC_V6_THIRD = 0x0D
    private const val DOC_V6_FOURTH = 0xB8
    private const val DOC_V6_FOURTH_INDEX = 3

    fun isPublic(address: InetAddress): Boolean {
        val jdkBlocked =
            address.isAnyLocalAddress ||
                address.isLoopbackAddress ||
                address.isLinkLocalAddress ||
                address.isSiteLocalAddress ||
                address.isMulticastAddress
        val bytes = address.address
        val rangeBlocked =
            when (bytes.size) {
                IPV4_LENGTH -> !isPublicV4(bytes)
                IPV6_LENGTH -> !isPublicV6(bytes)
                else -> true
            }
        return !jdkBlocked && !rangeBlocked
    }

    private fun unsigned(
        bytes: ByteArray,
        index: Int,
    ): Int = bytes[index].toInt() and BYTE_MASK

    private fun isPublicV4(bytes: ByteArray): Boolean {
        val a = unsigned(bytes, 0)
        val b = unsigned(bytes, 1)
        val c = unsigned(bytes, 2)
        val blocked =
            a == 0 ||
                a >= RESERVED_FIRST_MIN ||
                isPrivate1918(a, b) ||
                isCgnat(a, b) ||
                isSpecial192(a, b, c) ||
                isBenchmark(a, b) ||
                isDocumentation(a, b, c) ||
                a == LOOPBACK_FIRST_OCTET ||
                a == LINK_LOCAL_V4_FIRST_OCTET && b == LINK_LOCAL_V4_SECOND_OCTET ||
                a in MULTICAST_V4_FIRST_MIN..MULTICAST_V4_FIRST_MAX
        return !blocked
    }

    // RFC 1918 ranges, inlined above together with loopback 127/8, link-local 169.254/16 and
    // multicast 224/4: the JDK check in isPublic covers all of them for plain v4 only, so an
    // IPv4 embedded in an IPv6 form is judged here by exactly the same rules (V-2).
    private fun isPrivate1918(
        first: Int,
        second: Int,
    ): Boolean =
        first == PRIVATE_10_FIRST_OCTET ||
            first == PRIVATE_172_FIRST_OCTET && second in PRIVATE_172_SECOND_MIN..PRIVATE_172_SECOND_MAX ||
            first == PRIVATE_192_FIRST_OCTET && second == PRIVATE_192_SECOND_OCTET

    private fun isCgnat(
        first: Int,
        second: Int,
    ): Boolean = first == CGNAT_FIRST_OCTET && second in CGNAT_SECOND_MIN..CGNAT_SECOND_MAX

    private fun isSpecial192(
        first: Int,
        second: Int,
        third: Int,
    ): Boolean = first == NETWORK_FIRST_OCTET && second == 0 && (third == 0 || third == 2)

    private fun isBenchmark(
        first: Int,
        second: Int,
    ): Boolean = first == BENCHMARK_FIRST_OCTET && (second == BENCHMARK_SECOND_MIN || second == BENCHMARK_SECOND_MAX)

    private fun isDocumentation(
        first: Int,
        second: Int,
        third: Int,
    ): Boolean =
        first == BENCHMARK_FIRST_OCTET && second == DOC2_SECOND_OCTET && third == DOC2_THIRD_OCTET ||
            first == DOC3_FIRST_OCTET && second == 0 && third == DOC3_THIRD_OCTET

    private fun isPublicV6(bytes: ByteArray): Boolean {
        val embedded = EmbeddedIpv4.extractAll(bytes)
        val first = unsigned(bytes, 0)
        val second = unsigned(bytes, 1)
        val blocked =
            when {
                embedded.isNotEmpty() -> embedded.any { !isPublicV4(it) }
                EmbeddedIpv4.isNat64LocalUse(bytes) -> true
                first in ULA_FIRST_MIN..ULA_FIRST_MAX ->
                    true
                first == LINK_LOCAL_FIRST && second and LINK_LOCAL_SECOND_MASK == LINK_LOCAL_SECOND_VALUE ->
                    true
                first == MULTICAST_FIRST -> true
                isSpecial2001(bytes, first, second) -> true
                else -> false
            }
        return !blocked
    }

    /** 2001:db8::/32 (documentation) and 2001:0000::/32 (Teredo, refused outright). */
    private fun isSpecial2001(
        bytes: ByteArray,
        first: Int,
        second: Int,
    ): Boolean {
        if (first != DOC_V6_FIRST || second != DOC_V6_SECOND) return false
        val third = unsigned(bytes, 2)
        val fourth = unsigned(bytes, DOC_V6_FOURTH_INDEX)
        val documentation = third == DOC_V6_THIRD && fourth == DOC_V6_FOURTH
        val teredo = third == 0 && fourth == 0
        return documentation || teredo
    }
}
