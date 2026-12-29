package com.downloadmaster.core.security

import java.security.GeneralSecurityException
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val PREFIX = "enc1:"
private const val IV_BYTES = 12
private const val TAG_BITS = 128

/** AES-GCM for credentials kept in the database. The key never leaves [key]'s store. */
class SecretCipher(private val key: () -> SecretKey) {

    fun isEncrypted(value: String) = value.startsWith(PREFIX)

    fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        // The provider picks a fresh random IV for every call.
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val data = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return PREFIX + Base64.getEncoder().encodeToString(data)
    }

    /** Values written before encryption are returned as they are; unreadable ones become empty. */
    fun decrypt(value: String): String {
        if (!isEncrypted(value)) return value
        return try {
            val data = Base64.getDecoder().decode(value.removePrefix(PREFIX))
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, data, 0, IV_BYTES))
            }
            String(cipher.doFinal(data, IV_BYTES, data.size - IV_BYTES), Charsets.UTF_8)
        } catch (_: GeneralSecurityException) {
            ""
        } catch (_: IllegalArgumentException) {
            ""
        }
    }
}
