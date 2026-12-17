package com.tk.auth.internal

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.io.encoding.Base64

/**
 * Encrypts values with AES-GCM. The value's name is checked too, so that one value can't be swapped for another.
 * Takes the key as a function, so that tests can use a key that isn't in the Android Keystore.
 */
internal class AesGcmCipher(loadKey: () -> SecretKey) {
    private val key by lazy(loadKey) // tried again on the next call if it throws

    fun encrypt(value: String, name: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(name.encodeToByteArray())
        return Base64.encode(cipher.iv + cipher.doFinal(value.encodeToByteArray()))
    }

    /** Null if the value can never be decrypted, for example because the key is new. */
    fun decrypt(encrypted: String, name: String): String? {
        val key = key // outside the try: if the Keystore can't be used right now, throw instead of losing the value
        return try {
            val bytes = Base64.decode(encrypted)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, bytes, 0, IV_SIZE))
            cipher.updateAAD(name.encodeToByteArray())
            cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE).decodeToString()
        } catch (_: GeneralSecurityException) { // wrong key, key no longer valid, or damaged value
            null
        } catch (_: IllegalArgumentException) { // not Base64, or too short
            null
        }
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
        const val TAG_BITS = 128
    }
}

/** The key never leaves the Keystore. It is deleted with the app, and is not part of a backup. */
internal fun keystoreKey(alias: String): SecretKey {
    val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
    (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
    generator.init(
        KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build(),
    )
    return generator.generateKey()
}

private const val KEYSTORE = "AndroidKeyStore"