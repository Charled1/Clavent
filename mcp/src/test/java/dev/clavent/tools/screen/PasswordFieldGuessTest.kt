package dev.clavent.tools.screen

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A10: apps that forget isPassword still get their password fields guessed from editable hints. */
class PasswordFieldGuessTest {
    private fun guess(
        className: String = "android.widget.EditText",
        viewId: String? = null,
        hint: String? = null,
        editable: Boolean = true,
    ) = looksLikePasswordField(
        className = className,
        viewId = viewId,
        hint = hint,
        editable = editable,
    )

    @Test fun `password hints and ids guess a password field`() {
        assertTrue(guess(hint = "Şifre"))
        assertTrue(guess(hint = "Parola girin"))
        assertTrue(guess(hint = "Password"))
        assertTrue(guess(viewId = "com.example:id/login_password"))
        assertTrue(guess(viewId = "com.example:id/passwd"))
        assertTrue(guess(className = "com.android.keyguard.PasswordTextView"))
        assertTrue(guess(viewId = "com.example:id/pin"))
        assertTrue(guess(hint = "PIN"))
    }

    @Test fun `ordinary editable fields do not guess`() {
        assertFalse(guess(hint = "Mesaj yaz"))
        assertFalse(guess(hint = "Ara"))
        assertFalse(guess(viewId = "com.example:id/message_input"))
        assertFalse(guess(viewId = "com.example:id/shipping_address"))
        assertFalse(guess(viewId = "com.example:id/spin_count"))
        assertFalse(guess(hint = "E-posta adresi"))
    }

    @Test fun `non editable elements never guess, so their labels stay tappable`() {
        assertFalse(guess(hint = "Şifre", editable = false))
        assertFalse(
            guess(
                className = "android.widget.TextView",
                hint = "Şifremi unuttum",
                editable = false,
            ),
        )
    }
}
