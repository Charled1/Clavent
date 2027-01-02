package dev.clavent.pc

import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom

/** One question to the computer and its answer, over a connection of its own. */
fun interface PcLine {
    /** The words the computer answered; [IOException] when it could not be reached, or what came was not from it. */
    @Throws(IOException::class)
    fun ask(
        pair: PcPair,
        words: String,
    ): String
}

/** The real one: each known address in turn, the one that answered last time first. */
class SocketPcLine : PcLine {
    private val random = SecureRandom()

    @Volatile private var last: String? = null

    override fun ask(
        pair: PcPair,
        words: String,
    ): String {
        var why = IOException("no address")
        for (at in pair.at.sortedByDescending { it == last }) {
            val socket = Socket()
            try {
                socket.connect(InetSocketAddress(at, pair.port), CONNECT_MS)
            } catch (e: IOException) {
                why = e
                socket.close()
                continue
            }
            // From here the computer may have heard it, so no other address is tried with the same words.
            return socket.use { talk(it, pair, words) }.also { last = at }
        }
        throw why
    }

    private fun talk(
        socket: Socket,
        pair: PcPair,
        words: String,
    ): String {
        socket.soTimeout = ANSWER_MS
        val nonce = ByteArray(NONCE).also(random::nextBytes)
        socket.getOutputStream().run {
            write(PcSeal.frame(pair.id, PcSeal.seal(pair.key, nonce, PcSeal.up(pair.id), words)))
            flush()
        }
        val from = DataInputStream(socket.getInputStream())
        val size = from.readInt()
        if (size !in 1..MOST) throw IOException("size")
        val raw = ByteArray(size).also(from::readFully)
        return PcSeal.body(pair.id, raw)?.let { PcSeal.unseal(pair.key, PcSeal.down(pair.id, nonce), it) } ?: throw IOException("seal")
    }

    private companion object {
        const val CONNECT_MS = 2_500
        const val ANSWER_MS = 9_000
        const val NONCE = 12
        const val MOST = 2_000_000
    }
}
