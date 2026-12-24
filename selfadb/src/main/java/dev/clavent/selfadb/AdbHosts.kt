package dev.clavent.selfadb

import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface

/** A parsed IP literal: raw address bytes, plus the IPv6 `%scope` when one was written. */
internal class ParsedIpLiteral(
    val bytes: ByteArray,
    val scopeId: Int?,
    val scoped: Boolean,
)

/** Strict dotted-decimal IPv4 only: no shorthands, hex or octal spellings another parser could read as loopback. */
internal object Ipv4LiteralParser {
    private const val IPV4_OCTETS = 4
    private const val MAX_OCTET_TEXT = 3
    private const val MAX_OCTET_VALUE = 255
    private const val RADIX = 10

    fun parse(host: String): ByteArray? {
        val parts = host.split('.')
        var result: ByteArray? = null
        if (parts.size == IPV4_OCTETS) {
            val bytes = ByteArray(IPV4_OCTETS)
            var valid = true
            for ((index, part) in parts.withIndex()) {
                val value = parseOctet(part)
                if (value == null) {
                    valid = false
                    break
                }
                bytes[index] = value.toByte()
            }
            if (valid) result = bytes
        }
        return result
    }

    private fun parseOctet(part: String): Int? {
        var result: Int? = null
        if (part.isNotEmpty() && part.length <= MAX_OCTET_TEXT && part.all { it in '0'..'9' }) {
            val value = part.fold(0) { acc, ch -> acc * RADIX + (ch - '0') }
            if (value <= MAX_OCTET_VALUE) result = value
        }
        return result
    }
}

/**
 * Strict IPv6 literals (no DNS): `::` compression, an embedded dotted-quad tail, IPv4-mapped forms,
 * and a `%scope` suffix. A numeric scope must later match a scoped local address; a named scope
 * (interface name) cannot be compared against a locals list, so matching bytes are accepted for it.
 */
internal object Ipv6LiteralParser {
    private const val IPV6_ADDRESS_SIZE = 16
    private const val IPV6_GROUPS = 8
    private const val GROUP_BYTES = 2
    private const val MAX_GROUP_HEX_DIGITS = 4
    private const val HEX_RADIX = 16
    private const val BYTE_MASK = 0xff
    private const val GROUP_SHIFT = 8
    private const val MAX_SCOPE_PARTS = 2
    private const val SCOPE_PARTS_WITH_SCOPE = 2
    private const val IPV4_OCTETS = 4

    fun parse(host: String): ParsedIpLiteral? {
        val scopeParts = host.split('%')
        var result: ParsedIpLiteral? = null
        if (scopeParts.size <= MAX_SCOPE_PARTS) {
            val scoped = scopeParts.size == SCOPE_PARTS_WITH_SCOPE
            val scopeId = if (scoped) parseScopeId(scopeParts[1]) else null
            val scopeValid = !scoped || isValidScope(scopeParts[1], scopeId)
            val bytes = parseAddress(scopeParts[0])
            if (scopeValid && bytes != null) result = ParsedIpLiteral(bytes, scopeId, scoped)
        }
        return result
    }

    private fun parseScopeId(scope: String): Int? {
        var result: Int? = null
        if (scope.isNotEmpty() && scope.all { it in '0'..'9' }) result = scope.toIntOrNull()
        return result
    }

    /** A scope is a numeric id (parsed above, overflow rejected) or a plain interface name. */
    private fun isValidScope(
        scope: String,
        scopeId: Int?,
    ): Boolean {
        val numeric = scope.isNotEmpty() && scope.all { it in '0'..'9' }
        val nameLike =
            scope.isNotEmpty() &&
                scope.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-' || it == '.' }
        return if (numeric) scopeId != null else nameLike
    }

    private fun parseAddress(address: String): ByteArray? {
        var result: ByteArray? = null
        val compression = address.indexOf("::")
        val doubleCompression = compression >= 0 && address.indexOf("::", compression + 1) >= 0
        if (!doubleCompression) {
            val headText = if (compression >= 0) address.substring(0, compression) else address
            val tailText = if (compression >= 0) address.substring(compression + GROUP_BYTES) else ""
            val head = parseSide(headText, ipv4Allowed = compression < 0)
            val tail = if (compression >= 0) parseSide(tailText, ipv4Allowed = true) else emptyList()
            if (head != null && tail != null) result = assemble(head, tail, compression >= 0)
        }
        return result
    }

    private fun assemble(
        head: List<Int>,
        tail: List<Int>,
        compressed: Boolean,
    ): ByteArray? {
        val explicit = head.size + tail.size
        var result: ByteArray? = null
        if (!compressed && explicit == IPV6_GROUPS) {
            result = groupsToBytes(head)
        } else if (compressed && explicit < IPV6_GROUPS) {
            result = groupsToBytes(head + List(IPV6_GROUPS - explicit) { 0 } + tail)
        }
        return result
    }

    private fun groupsToBytes(groups: List<Int>): ByteArray =
        ByteArray(IPV6_ADDRESS_SIZE).also { bytes ->
            groups.forEachIndexed { index, group ->
                bytes[index * GROUP_BYTES] = (group ushr GROUP_SHIFT).toByte()
                bytes[index * GROUP_BYTES + 1] = group.toByte()
            }
        }

    /** One side of a (possibly `::`-split) IPv6 address; a dotted-quad tail counts as two groups. */
    private fun parseSide(
        side: String,
        ipv4Allowed: Boolean,
    ): List<Int>? {
        var result: List<Int>? = emptyList()
        if (side.isNotEmpty()) {
            val parts = side.split(':')
            val groups = mutableListOf<Int>()
            var valid = true
            for ((index, part) in parts.withIndex()) {
                val parsed = parseGroup(part, ipv4Allowed && index == parts.lastIndex)
                if (parsed == null) {
                    valid = false
                    break
                }
                groups += parsed
            }
            result = if (valid) groups else null
        }
        return result
    }

    private fun parseGroup(
        part: String,
        ipv4Allowed: Boolean,
    ): List<Int>? {
        var result: List<Int>? = null
        if ('.' in part) {
            if (ipv4Allowed) result = ipv4Groups(part)
        } else if (part.isNotEmpty() && part.length <= MAX_GROUP_HEX_DIGITS && part.all { isHexDigit(it) }) {
            result = listOf(part.toInt(HEX_RADIX))
        }
        return result
    }

    private fun ipv4Groups(part: String): List<Int>? {
        val v4 = Ipv4LiteralParser.parse(part)
        var result: List<Int>? = null
        if (v4 != null) {
            result =
                (0 until IPV4_OCTETS step GROUP_BYTES).map { offset ->
                    ((v4[offset].toInt() and BYTE_MASK) shl GROUP_SHIFT) or (v4[offset + 1].toInt() and BYTE_MASK)
                }
        }
        return result
    }

    private fun isHexDigit(char: Char): Boolean = char in '0'..'9' || char in 'a'..'f' || char in 'A'..'F'
}

/**
 * Where a self-ADB socket may go (ADR-0063): the checked answer is an already-resolved address, the host
 * string is never handed to the resolver (no DNS), and the only socket target v1 allows is 127.0.0.1 itself.
 * mDNS results are accepted only when they name one of this device's own interface addresses; the actual
 * connection still goes to loopback.
 */
object AdbHosts {
    private const val LOOPBACK_FIRST_OCTET = 127
    private val LOOPBACK_V4 = byteArrayOf(LOOPBACK_FIRST_OCTET.toByte(), 0, 0, 1)
    private const val IPV6_ADDRESS_SIZE = 16
    private const val GROUP_BYTES = 2
    private const val BYTE_MASK = 0xff
    private const val IPV4_MAPPED_MARKER = 10

    fun loopbackSocketAddress(
        host: String,
        port: Int,
    ): InetSocketAddress? = loopbackAddress(host)?.let { InetSocketAddress(it, port) }

    fun loopbackAddress(host: String): InetAddress? {
        val normalized = host.trim().removeSurrounding("[", "]")
        val isLocalhost = normalized.equals("localhost", ignoreCase = true)
        val isLocalhostDot = normalized.equals("localhost.", ignoreCase = true)
        val parsed = parseLiteral(normalized)
        val loopbackLiteral = parsed != null && isLoopbackBytes(parsed.bytes)
        return if (isLocalhost || isLocalhostDot || loopbackLiteral) {
            InetAddress.getByAddress(null, LOOPBACK_V4)
        } else {
            null
        }
    }

    /** The addresses of this device's network interfaces, for validating mDNS results without any DNS lookup. */
    fun localInterfaceAddresses(): List<InetAddress> =
        runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().flatMap { it.inetAddresses.toList() }
        }.getOrDefault(emptyList())

    /** True when [host] is a strict literal naming loopback or one of [locals]; hostnames are never true. */
    fun isOwnAddress(
        host: String,
        locals: List<InetAddress>,
    ): Boolean {
        val parsed = parseLiteral(host)
        return loopbackAddress(host) != null ||
            (parsed != null && locals.any { sameAddress(parsed, it) })
    }

    private fun sameAddress(
        target: ParsedIpLiteral,
        local: InetAddress,
    ): Boolean {
        val bytesMatch = addressesMatch(target.bytes, local.address)
        val scopeMatches =
            !target.scoped ||
                target.scopeId == null ||
                local !is Inet6Address ||
                local.scopeId == 0 ||
                local.scopeId == target.scopeId
        return bytesMatch && scopeMatches
    }

    private fun addressesMatch(
        target: ByteArray,
        local: ByteArray,
    ): Boolean {
        val targetV4 = ipv4Bytes(target)
        val localV4 = ipv4Bytes(local)
        val mappedMatch = targetV4 != null && localV4 != null && targetV4.contentEquals(localV4)
        return target.contentEquals(local) || mappedMatch
    }

    /** The IPv4 bytes of a 4-byte address or an IPv4-mapped 16-byte one (`::ffff:a.b.c.d`); null otherwise. */
    private fun ipv4Bytes(bytes: ByteArray): ByteArray? {
        var result: ByteArray? = null
        if (bytes.size == LOOPBACK_V4.size) {
            result = bytes
        } else if (bytes.size == IPV6_ADDRESS_SIZE && isIpv4Mapped(bytes)) {
            result = bytes.copyOfRange(IPV4_MAPPED_MARKER + GROUP_BYTES, IPV6_ADDRESS_SIZE)
        }
        return result
    }

    private fun isIpv4Mapped(bytes: ByteArray): Boolean =
        bytes
            .copyOfRange(0, IPV4_MAPPED_MARKER)
            .all { it == 0.toByte() } &&
            bytes[IPV4_MAPPED_MARKER].toInt() and BYTE_MASK == BYTE_MASK &&
            bytes[IPV4_MAPPED_MARKER + 1].toInt() and BYTE_MASK == BYTE_MASK

    private fun isLoopbackBytes(bytes: ByteArray): Boolean {
        // Exactly 127.0.0.1 (or ::1 / its IPv4-mapped form) — the rest of 127/8 is not a socket target.
        val v4 = ipv4Bytes(bytes)
        return when {
            v4 != null -> v4.contentEquals(LOOPBACK_V4)
            bytes.size == IPV6_ADDRESS_SIZE ->
                bytes.dropLast(1).all { it == 0.toByte() } && bytes[IPV6_ADDRESS_SIZE - 1] == 1.toByte()
            else -> false
        }
    }

    private fun parseLiteral(raw: String): ParsedIpLiteral? {
        val host = raw.trim().removeSurrounding("[", "]")
        var result: ParsedIpLiteral? = null
        if (host.isNotEmpty()) {
            result =
                if (':' in host) {
                    Ipv6LiteralParser.parse(host)
                } else {
                    Ipv4LiteralParser.parse(host)?.let { ParsedIpLiteral(it, scopeId = null, scoped = false) }
                }
        }
        return result
    }
}
