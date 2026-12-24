/*
 * Portions derived from Mika (Apache-2.0), modified by the Clavent authors.
 * See third_party/mika/LICENSE and third_party/mika/NOTICE.
 */

package dev.clavent.selfadb

import android.net.ssl.SSLSockets
import android.os.Build
import androidx.annotation.RequiresApi
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509ExtendedTrustManager

/** TLS 1.3 exporter secret (RFC 8446 section 7.5); Android exposes it only from API 31, tests inject a fake. */
fun interface KeyingMaterialExporter {
    fun export(
        socket: SSLSocket,
        label: String,
        length: Int,
    ): ByteArray
}

/** The platform exporter: `SSLSockets.exportKeyingMaterial`, API 31+ (the class exists from API 29). */
object PlatformKeyingMaterialExporter : KeyingMaterialExporter {
    @RequiresApi(Build.VERSION_CODES.S)
    override fun export(
        socket: SSLSocket,
        label: String,
        length: Int,
    ): ByteArray {
        val material = SSLSockets.exportKeyingMaterial(socket, label, null, length)
        return checkNotNull(material) { "exporter returned no material" }
    }
}

/**
 * adb's TLS 1.3 profile: both sides present a self-signed certificate and neither verifies the chain.
 * Identity for pairing comes from SPAKE2 binding to the exporter secret; for connecting, adbd compares
 * the certificate public key it stored during pairing.
 */
class AdbTls(
    val identity: AdbIdentity,
    private val exporter: KeyingMaterialExporter,
) {
    val context: SSLContext by lazy {
        val sslContext = SSLContext.getInstance("TLS")
        val keyManager = FixedKeyManager(identity.keyPair.private, identity.certificate)
        sslContext.init(arrayOf(keyManager), arrayOf(TrustEveryone), null)
        sslContext
    }

    /**
     * This layer enforces loopback itself (ADR-0063): callers check first, but a future caller that
     * forgets must still not be able to aim the adb client (and our paired certificate) off this device.
     */
    private fun requireLoopback(target: InetSocketAddress) {
        val address =
            target.address
                ?: throw IllegalArgumentException("adb TLS target must be a resolved loopback address")
        require(address.isLoopbackAddress) { "adb TLS target must be loopback" }
    }

    /** Connects to an already-checked [target] and completes the TLS handshake; the host is never re-resolved. */
    @Throws(IOException::class)
    fun connect(
        target: InetSocketAddress,
        timeoutMs: Int,
    ): SSLSocket {
        requireLoopback(target)
        val plain = Socket()
        try {
            plain.tcpNoDelay = true
            plain.connect(target, timeoutMs)
            plain.soTimeout = timeoutMs
        } catch (failure: IOException) {
            plain.close()
            throw failure
        }
        return wrap(plain, target, client = true)
    }

    /** Upgrades an existing plain socket to TLS; client = false exists for the fake-device tests. */
    @Throws(IOException::class)
    fun wrap(
        plain: Socket,
        target: InetSocketAddress,
        client: Boolean,
    ): SSLSocket {
        requireLoopback(target)
        val remote = plain.inetAddress
        require(remote == null || remote.isLoopbackAddress) { "adb TLS socket must be loopback" }
        val host = target.address?.hostAddress ?: throw IllegalArgumentException("adb address must be resolved")
        val socket = context.socketFactory.createSocket(plain, host, target.port, true) as SSLSocket
        try {
            socket.enabledProtocols = arrayOf(TLS_VERSION)
            socket.useClientMode = client
            if (!client) socket.needClientAuth = true
            socket.startHandshake()
        } catch (failure: IOException) {
            socket.close()
            throw failure
        }
        return socket
    }

    fun exportKeyingMaterial(
        socket: SSLSocket,
        label: String,
        length: Int,
    ): ByteArray = exporter.export(socket, label, length)

    private class FixedKeyManager(
        private val key: PrivateKey,
        private val certificate: X509Certificate,
    ) : X509ExtendedKeyManager() {
        override fun getClientAliases(
            keyType: String?,
            issuers: Array<out Principal>?,
        ): Array<String> = arrayOf(ALIAS)

        override fun chooseClientAlias(
            keyType: Array<String>?,
            issuers: Array<out Principal>?,
            socket: Socket?,
        ): String? = ALIAS

        override fun chooseEngineClientAlias(
            keyType: Array<String>?,
            issuers: Array<out Principal>?,
            engine: SSLEngine?,
        ): String? = ALIAS

        override fun getServerAliases(
            keyType: String?,
            issuers: Array<out Principal>?,
        ): Array<String> = arrayOf(ALIAS)

        override fun chooseServerAlias(
            keyType: String?,
            issuers: Array<out Principal>?,
            socket: Socket?,
        ): String? = ALIAS

        override fun chooseEngineServerAlias(
            keyType: String?,
            issuers: Array<out Principal>?,
            engine: SSLEngine?,
        ): String? = ALIAS

        override fun getCertificateChain(alias: String?): Array<X509Certificate> = arrayOf(certificate)

        override fun getPrivateKey(alias: String?): PrivateKey = key
    }

    // adb does not verify certificate chains: pairing identity is bound by SPAKE2, connecting by the stored key.
    private object TrustEveryone : X509ExtendedTrustManager() {
        override fun checkClientTrusted(
            chain: Array<out X509Certificate>?,
            authType: String?,
        ) = Unit

        override fun checkClientTrusted(
            chain: Array<out X509Certificate>?,
            authType: String?,
            socket: Socket?,
        ) = Unit

        override fun checkClientTrusted(
            chain: Array<out X509Certificate>?,
            authType: String?,
            engine: SSLEngine?,
        ) = Unit

        override fun checkServerTrusted(
            chain: Array<out X509Certificate>?,
            authType: String?,
        ) = Unit

        override fun checkServerTrusted(
            chain: Array<out X509Certificate>?,
            authType: String?,
            socket: Socket?,
        ) = Unit

        override fun checkServerTrusted(
            chain: Array<out X509Certificate>?,
            authType: String?,
            engine: SSLEngine?,
        ) = Unit

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    companion object {
        private const val ALIAS = "adb"
        private const val TLS_VERSION = "TLSv1.3"
    }
}
