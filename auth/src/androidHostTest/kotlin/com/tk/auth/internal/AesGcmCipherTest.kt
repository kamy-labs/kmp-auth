package com.tk.auth.internal

import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

/** Uses a key from the computer's Java, since the Android Keystore only exists on a phone. */
class AesGcmCipherTest {
    private fun newKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val key = newKey()
    private val cipher = AesGcmCipher { key }

    @Test
    fun decryptsWhatItEncrypted() {
        val encrypted = cipher.encrypt("secret-token", "session")

        assertFalse("secret-token" in encrypted)
        assertEquals("secret-token", cipher.decrypt(encrypted, "session"))
    }

    @Test
    fun sameValueGivesDifferentText() {
        assertNotEquals(cipher.encrypt("secret-token", "session"), cipher.encrypt("secret-token", "session"))
    }

    @Test
    fun otherKeyGivesNull() { // like a backup restored on another phone
        val encrypted = cipher.encrypt("secret-token", "session")
        val otherKey = newKey()

        assertNull(AesGcmCipher { otherKey }.decrypt(encrypted, "session"))
    }

    @Test
    fun valueSavedUnderAnotherNameGivesNull() {
        val encrypted = cipher.encrypt("secret-token", "session")

        assertNull(cipher.decrypt(encrypted, "guest_secret"))
    }

    @Test
    fun damagedValueGivesNull() {
        val encrypted = cipher.encrypt("secret-token", "session")

        assertNull(cipher.decrypt(encrypted.dropLast(4) + "AAAA", "session"))
        assertNull(cipher.decrypt("not base64!", "session"))
        assertNull(cipher.decrypt("AAAA", "session"))
    }

    @Test
    fun keyThatCantBeLoadedThrows() { // the value is kept, and AuthManager tries again
        val broken = AesGcmCipher { throw java.security.KeyStoreException("busy") }

        assertFailsWith<java.security.KeyStoreException> { broken.decrypt("AAAA", "session") }
    }
}