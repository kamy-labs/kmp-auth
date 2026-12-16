package com.tk.auth.internal

/** Keeps small values encrypted on the device. */
internal interface SecureStorage {
    /**
     * Null if there is no value, or if it can never be read again, for example because its key is gone.
     * Throws if the storage can't be read right now, so that this isn't mistaken for "signed out".
     */
    suspend fun read(key: String): String?

    /** Saves [value], or removes it when null. Throws if that fails. */
    suspend fun write(key: String, value: String?)
}