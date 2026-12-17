package com.tk.auth.internal

import kotlin.io.encoding.Base64
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Values that belong to this installation. They are created on first use and survive a logout;
 * the guest secret is removed when the account is deleted.
 */
@OptIn(ExperimentalUuidApi::class)
internal class DeviceIdentity(private val storage: SecureStorage) {
    private val mutex = Mutex()
    private val cache = mutableMapOf<String, String>() // the device ID is read for every request

    suspend fun deviceId(): String = readOrCreate(DEVICE_ID) { Uuid.random().toString() }

    /** The guest account's password. If it is lost, so is the account. */
    suspend fun guestSecret(): String = readOrCreate(GUEST_SECRET) {
        // Uuid.random() is cryptographically secure. Two of them give 32 bytes.
        val bytes = Uuid.random().toByteArray() + Uuid.random().toByteArray()
        Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(bytes)
    }

    /** After an account deletion, so that the next guest login creates a new account. */
    suspend fun forgetGuestSecret(): Unit = mutex.withLock {
        storage.write(GUEST_SECRET, null)
        cache.remove(GUEST_SECRET) // only after the write, so memory and storage agree if it fails
    }

    private suspend fun readOrCreate(key: String, create: () -> String): String = mutex.withLock {
        cache.getOrPut(key) {
            storage.read(key) ?: create().also { storage.write(key, it) }
        }
    }

    private companion object {
        const val DEVICE_ID = "device_id"
        const val GUEST_SECRET = "guest_secret"
    }
}
