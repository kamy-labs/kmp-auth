package com.tk.auth.internal

import kotlin.io.encoding.Base64
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Values that belong to this installation. They are created on first use and survive a logout. */
@OptIn(ExperimentalUuidApi::class)
internal class DeviceIdentity(private val storage: SecureStorage) {
    private val mutex = Mutex()
    private val cache = mutableMapOf<String, String>() // the device ID is read for every request

    suspend fun deviceId(): String = readOrCreate("device_id") { Uuid.random().toString() }

    /** The guest account's password. If it is lost, so is the account. */
    suspend fun guestSecret(): String = readOrCreate("guest_secret") {
        // Uuid.random() is cryptographically secure. Two of them give 32 bytes.
        val bytes = Uuid.random().toByteArray() + Uuid.random().toByteArray()
        Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(bytes)
    }

    private suspend fun readOrCreate(key: String, create: () -> String): String = mutex.withLock {
        cache.getOrPut(key) {
            storage.read(key) ?: create().also { storage.write(key, it) }
        }
    }
}