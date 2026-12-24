package dev.clavent.policy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** D.14: a notification action works only with the nonce issued for it, and an approval's only once. */
class ActionNonceTest {
    private val n = ActionNonce()

    @Test
    fun `right nonce is consumed once`() {
        val v = n.issue("approval:101")
        assertTrue(n.consume("approval:101", v))
        assertFalse(n.consume("approval:101", v))
    }

    @Test
    fun `wrong, other key, null and revoked nonces fail`() {
        val v = n.issue("approval:101")
        assertFalse(n.consume("approval:101", "x$v"))
        assertFalse(n.consume("approval:102", v))
        assertFalse(n.consume("approval:101", null))
        n.revoke("approval:101")
        assertFalse(n.consume("approval:101", v))
    }

    @Test
    fun `check keeps the nonce and reissue invalidates the old one`() {
        val v = n.issue("working")
        assertTrue(n.check("working", v))
        assertTrue(n.check("working", v))
        val w = n.issue("working")
        assertNotEquals(v, w)
        assertFalse(n.check("working", v))
        assertTrue(n.check("working", w))
    }

    @Test
    fun `a fresh store knows no nonce from before`() {
        val v = n.issue("approval:101")
        assertFalse(ActionNonce().consume("approval:101", v))
    }

    @Test
    fun `nonces are long and url safe`() {
        val v = n.issue("k")
        assertTrue(v, v.length >= 22 && v.all { it.isLetterOrDigit() || it == '-' || it == '_' })
    }
}
