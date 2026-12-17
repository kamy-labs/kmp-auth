package com.tk.auth.internal

import com.tk.auth.Provider
import com.tk.network.ApiResult
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

/** The providers the server allows. Loaded once per app start; the saved copy is used if that fails. */
internal class ProvidersCache(
    private val repository: AuthRepository,
    private val storage: SecureStorage,
    private val platform: String,
) {
    private val mutex = Mutex()
    private var loaded: List<Provider>? = null

    /** Fails only if the server can't be reached and nothing was saved earlier. */
    suspend fun get(): ApiResult<List<Provider>> = mutex.withLock {
        loaded?.let { return ApiResult.Success(it, 200) }
        when (val result = repository.providers(platform)) {
            is ApiResult.Success -> {
                loaded = result.data
                ignoreStorageErrors { storage.write(KEY, Json.encodeToString(result.data)) }
                result
            }
            is ApiResult.Failure -> {
                val saved = ignoreStorageErrors {
                    storage.read(KEY)?.let { Json.decodeFromString<List<Provider>>(it) }
                }
                saved?.let { ApiResult.Success(it, 200) } ?: result
            }
        }
    }

    /** The saved copy is only a fallback, so a problem with it must not stop a login. */
    private inline fun <T> ignoreStorageErrors(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val KEY = "providers"
    }
}