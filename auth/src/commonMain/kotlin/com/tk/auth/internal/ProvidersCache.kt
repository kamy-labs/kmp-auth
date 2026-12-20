package com.tk.auth.internal

import com.tk.auth.Provider
import com.tk.network.ApiResult
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The providers the server allows. A list is reused for [ttl], also after an app restart; once it is older the server
 * is asked again, and the old list is used only if that fails. A [ttl] of zero turns all of this off.
 */
internal class ProvidersCache(
    private val repository: AuthRepository,
    private val storage: SecureStorage,
    private val platform: String,
    private val ttl: Duration,
    private val now: () -> Long,
) {
    private val mutex = Mutex()
    private var cached: CachedProviders? = null

    /** Calls made at the same time share one request. Fails only if the server does and nothing was cached earlier. */
    suspend fun get(): ApiResult<List<Provider>> {
        if (ttl == Duration.ZERO) return repository.providers(platform)
        return mutex.withLock {
            val saved = cached ?: readSaved()?.also { cached = it }
            if (saved != null && saved.isFresh()) return ApiResult.Success(saved.providers, 200)
            when (val result = repository.providers(platform)) {
                is ApiResult.Success -> result.also { if (it.data.isNotEmpty()) save(it.data) }
                is ApiResult.Failure -> saved?.let { ApiResult.Success(it.providers, 200) } ?: result
            }
        }
    }

    /** A negative age means that the device's clock was set back, so the real age is unknown. */
    private fun CachedProviders.isFresh(): Boolean = now() - savedAtEpochMs in 0 until ttl.inWholeMilliseconds

    private suspend fun readSaved(): CachedProviders? = ignoreStorageErrors {
        storage.read(KEY)?.let { Json.decodeFromString<CachedProviders>(it) }
    }

    private suspend fun save(providers: List<Provider>) {
        val new = CachedProviders(providers, savedAtEpochMs = now())
        cached = new
        ignoreStorageErrors { storage.write(KEY, Json.encodeToString(new)) }
    }

    /** The saved copy only spares a request, so a problem with it must not stop a login. */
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

@Serializable
internal class CachedProviders(
    val providers: List<Provider>,
    val savedAtEpochMs: Long,
)
