package com.downloadmaster.core.security

import javax.crypto.KeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

class SecretCipherTest {
    private fun key() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test fun roundTripsWithoutStoringPlainText() {
        val secret = key()
        val cipher = SecretCipher { secret }
        val first = cipher.encrypt("Cookie: session=abc\nAuthorization: Bearer t")
        assertFalse("session" in first)
        assertNotEquals("a fresh IV each time", first, cipher.encrypt("Cookie: session=abc\nAuthorization: Bearer t"))
        assertEquals("Cookie: session=abc\nAuthorization: Bearer t", cipher.decrypt(first))
    }

    @Test fun handlesLegacyTamperedAndForeignValues() {
        val secret = key()
        val cipher = SecretCipher { secret }
        assertEquals("Referer: x", cipher.decrypt("Referer: x"))
        assertEquals("", cipher.encrypt(""))
        val sealed = cipher.encrypt("a: b")
        val other = key()
        assertEquals("", SecretCipher { other }.decrypt(sealed))
        assertEquals("", cipher.decrypt("enc1:!!!"))
    }
}
