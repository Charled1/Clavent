package dev.clavent.apivault

/**
 * IPv4 addresses embedded in IPv6 forms (hardening of ADR-0067 §3, see the Uygulama notu):
 * the allowlist judges the embedded IPv4 with the IPv4 rules instead of waving the IPv6
 * wrapper through. Covered forms: v4-mapped `::ffff:a.b.c.d`, the deprecated v4-compatible
 * `::a.b.c.d`, SIIT IPv4-translated `::ffff:0:0/96` (marker in bytes 8..9, last 4 bytes),
 * NAT64 well-known prefix `64:ff9b::/96` (last 4 bytes), the NAT64 local-use prefix
 * `64:ff9b:1::/48` and 6to4 `2002::/16` (bytes 2..5). The local-use prefix lets the operator
 * pick any RFC 6052 layout (/48, /56, /64 or /96), so the address alone does not say where
 * the IPv4 sits: [extractAll] returns every layout's reading and the caller refuses the
 * address when any reading is non-public. Teredo `2001:0000::/32` carries no judgeable
 * embedded address of this kind and is refused outright by [PublicAddresses].
 */
internal object EmbeddedIpv4 {
    private const val BYTE_MASK = 0xFF
    private const val IPV6_LENGTH = 16
    private const val EMBEDDED_V4_START = 12
    private const val V4_MAPPED_PREFIX_LENGTH = 10
    private const val V4_MAPPED_MARKER_FIRST_INDEX = 10
    private const val V4_MAPPED_MARKER_SECOND_INDEX = 11
    private const val MAPPED_MARKER = 0xFF
    private const val NAT64_SECOND = 0x64
    private const val NAT64_THIRD = 0xFF
    private const val NAT64_FOURTH = 0x9B
    private const val NAT64_FOURTH_INDEX = 3
    private const val NAT64_MIDDLE_START = 4
    private const val SIIT_MARKER_FIRST_INDEX = 8
    private const val SIIT_MARKER_SECOND_INDEX = 9
    private const val SIIT_ZERO_FIRST_INDEX = 10
    private const val SIIT_ZERO_SECOND_INDEX = 11
    private const val NAT64_LOCAL_USE_FIFTH_INDEX = 4
    private const val NAT64_LOCAL_USE_SIXTH_INDEX = 5
    private const val NAT64_LOCAL_USE_SIXTH = 1
    private const val LOCAL_USE_INDEX_6 = 6
    private const val LOCAL_USE_INDEX_7 = 7
    private const val LOCAL_USE_INDEX_9 = 9
    private const val LOCAL_USE_INDEX_10 = 10
    private const val LOCAL_USE_INDEX_11 = 11
    private const val LOCAL_USE_INDEX_15 = 15
    private const val SIX_TO_FOUR_FIRST = 0x20
    private const val SIX_TO_FOUR_SECOND = 0x02
    private const val SIX_TO_FOUR_V4_START = 2
    private const val SIX_TO_FOUR_V4_END = 6

    /**
     * Byte indices of the embedded IPv4 under each RFC 6052 layout (/48, /56, /64, /96) inside
     * the /48 prefix. Every layout skips byte 8, the reserved "u" octet.
     */
    private val LOCAL_USE_READING_INDICES =
        listOf(
            intArrayOf(LOCAL_USE_INDEX_6, LOCAL_USE_INDEX_7, LOCAL_USE_INDEX_9, LOCAL_USE_INDEX_10),
            intArrayOf(LOCAL_USE_INDEX_7, LOCAL_USE_INDEX_9, LOCAL_USE_INDEX_10, LOCAL_USE_INDEX_11),
            intArrayOf(LOCAL_USE_INDEX_9, LOCAL_USE_INDEX_10, LOCAL_USE_INDEX_11, EMBEDDED_V4_START),
            intArrayOf(
                EMBEDDED_V4_START,
                EMBEDDED_V4_START + 1,
                EMBEDDED_V4_START + 2,
                LOCAL_USE_INDEX_15,
            ),
        )

    /** The embedded IPv4 bytes of [bytes], or null when the address embeds none of the covered forms. */
    fun extract(bytes: ByteArray): ByteArray? =
        when {
            isV4Mapped(bytes) || isIpv4Compatible(bytes) || isSiit(bytes) || isNat64(bytes) ->
                bytes.copyOfRange(EMBEDDED_V4_START, IPV6_LENGTH)
            is6to4(bytes) -> bytes.copyOfRange(SIX_TO_FOUR_V4_START, SIX_TO_FOUR_V4_END)
            else -> null
        }

    /**
     * Every embedded-IPv4 reading of [bytes]: one entry for the fixed-layout forms, and one
     * per RFC 6052 layout for the NAT64 local-use prefix. Readings whose first octet is zero
     * are dropped there: they are the zero padding of a different layout, never a target a
     * translator forwards to (the remaining all-zero case is refused by the caller).
     */
    fun extractAll(bytes: ByteArray): List<ByteArray> =
        if (isNat64LocalUse(bytes)) {
            LOCAL_USE_READING_INDICES.mapNotNull { indices ->
                indices.map { bytes[it] }.takeIf { it.first().toInt() != 0 }?.toByteArray()
            }
        } else {
            listOfNotNull(extract(bytes))
        }

    /** True for the RFC 8215 NAT64 local-use prefix `64:ff9b:1::/48` (first 6 bytes fixed). */
    fun isNat64LocalUse(bytes: ByteArray): Boolean =
        unsigned(bytes, 0) == 0 &&
            unsigned(bytes, 1) == NAT64_SECOND &&
            unsigned(bytes, 2) == NAT64_THIRD &&
            unsigned(bytes, NAT64_FOURTH_INDEX) == NAT64_FOURTH &&
            unsigned(bytes, NAT64_LOCAL_USE_FIFTH_INDEX) == 0 &&
            unsigned(bytes, NAT64_LOCAL_USE_SIXTH_INDEX) == NAT64_LOCAL_USE_SIXTH

    private fun isV4Mapped(bytes: ByteArray): Boolean =
        allZero(bytes, 0, V4_MAPPED_PREFIX_LENGTH) &&
            unsigned(bytes, V4_MAPPED_MARKER_FIRST_INDEX) == MAPPED_MARKER &&
            unsigned(bytes, V4_MAPPED_MARKER_SECOND_INDEX) == MAPPED_MARKER

    private fun isIpv4Compatible(bytes: ByteArray): Boolean =
        allZero(bytes, 0, EMBEDDED_V4_START) &&
            (EMBEDDED_V4_START until IPV6_LENGTH).any { bytes[it].toInt() != 0 }

    private fun isSiit(bytes: ByteArray): Boolean =
        allZero(bytes, 0, SIIT_MARKER_FIRST_INDEX) &&
            unsigned(bytes, SIIT_MARKER_FIRST_INDEX) == MAPPED_MARKER &&
            unsigned(bytes, SIIT_MARKER_SECOND_INDEX) == MAPPED_MARKER &&
            unsigned(bytes, SIIT_ZERO_FIRST_INDEX) == 0 &&
            unsigned(bytes, SIIT_ZERO_SECOND_INDEX) == 0

    private fun isNat64(bytes: ByteArray): Boolean =
        unsigned(bytes, 0) == 0 &&
            unsigned(bytes, 1) == NAT64_SECOND &&
            unsigned(bytes, 2) == NAT64_THIRD &&
            unsigned(bytes, NAT64_FOURTH_INDEX) == NAT64_FOURTH &&
            allZero(bytes, NAT64_MIDDLE_START, EMBEDDED_V4_START)

    private fun is6to4(bytes: ByteArray): Boolean {
        return unsigned(bytes, 0) == SIX_TO_FOUR_FIRST && unsigned(bytes, 1) == SIX_TO_FOUR_SECOND
    }

    private fun allZero(
        bytes: ByteArray,
        from: Int,
        until: Int,
    ): Boolean = (from until until).all { bytes[it].toInt() == 0 }

    private fun unsigned(
        bytes: ByteArray,
        index: Int,
    ): Int = bytes[index].toInt() and BYTE_MASK
}
