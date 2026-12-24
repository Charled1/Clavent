package dev.clavent.tools.screen

/**
 * A10: some apps never mark their password box `isPassword`, so the typed secret would otherwise
 * ride back in plain text. An editable field whose class, view id or hint names a password/PIN
 * is treated as a password field everywhere a node is built or rendered. Editable-only on
 * purpose: a "Şifremi unuttum" button keeps its label and stays tappable.
 */
fun looksLikePasswordField(
    className: String,
    viewId: String?,
    hint: String?,
    editable: Boolean,
): Boolean {
    if (!editable) return false
    val tokens =
        listOf(className, viewId.orEmpty(), hint.orEmpty()).flatMap { it.lowercase().split(TOKEN_SPLIT) }
    return tokens.any { token -> isPasswordToken(token) }
}

private fun isPasswordToken(token: String): Boolean =
    token == "pin" ||
        token.startsWith("pincode") ||
        token.startsWith("pinentry") ||
        token.startsWith("şifre") ||
        token.startsWith("sifre") ||
        token.startsWith("parola") ||
        "password" in token ||
        "passwd" in token ||
        "passcode" in token

private val TOKEN_SPLIT = Regex("[^a-z0-9çğıöşü]+")
