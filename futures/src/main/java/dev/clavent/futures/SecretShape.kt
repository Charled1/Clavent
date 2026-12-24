package dev.clavent.futures

/** What a pasted Binance secret looks like; only an HMAC secret can sign this app's requests. */
enum class SecretShape { HMAC, PRIVATE_KEY, OTHER }

private val HMAC_SECRET = Regex("[A-Za-z0-9]{64}")

/** Binance's "System generated" keys have a 64-character letters-and-digits secret; Ed25519/RSA keys paste as a key file. */
fun secretShape(secret: String): SecretShape {
    val text = secret.trim()
    return when {
        HMAC_SECRET.matches(text) -> SecretShape.HMAC
        text.contains("-----BEGIN") -> SecretShape.PRIVATE_KEY
        else -> SecretShape.OTHER
    }
}
