package com.downloadmaster.core.database

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import com.downloadmaster.core.security.SecretCipher
import javax.inject.Inject

private const val ALIAS = "downloadmaster.secrets"
private const val PROVIDER = "AndroidKeyStore"

/** An AES key that is generated inside the Android Keystore and cannot be exported. */
internal object KeystoreKey {
    private var cached: SecretKey? = null

    @Synchronized
    fun get(): SecretKey = cached ?: load().also { cached = it }

    private fun load(): SecretKey {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }
}

/** Encrypts headers that earlier versions stored as plain text. */
class SecretsMigration @Inject constructor(
    private val database: AppDatabase,
    private val cipher: SecretCipher,
) {
    suspend fun run() {
        database.downloads().plainHeaders().forEach {
            database.downloads().setHeaders(it.id, cipher.encrypt(it.headers))
        }
    }
}
