package com.tk.auth.internal

import kotlinx.coroutines.yield

/** Keeps the values in memory. Two stores that share one of these behave like an app restart. */
internal class FakeSecureStorage : SecureStorage {
    val values = mutableMapOf<String, String>()
    var readError: Exception? = null
    var writeError: Exception? = null

    override suspend fun read(key: String): String? {
        yield() // lets other coroutines run, like real storage does
        readError?.let { throw it }
        return values[key]
    }

    override suspend fun write(key: String, value: String?) {
        yield()
        writeError?.let { throw it }
        if (value == null) values.remove(key) else values[key] = value
    }
}