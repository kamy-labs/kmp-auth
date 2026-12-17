package com.tk.auth.internal

import com.tk.auth.Provider
import com.tk.network.ApiResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

class ProvidersCacheTest {
    private val repository = FakeAuthRepository()
    private val storage = FakeSecureStorage()
    private val guestOnly = ApiResult.Success(listOf(Provider("guest", "device_secret")), 200)

    private fun cache() = ProvidersCache(repository, storage, platform = "android")

    @Test
    fun loadsOncePerAppStart() = runTest {
        val cache = cache()

        assertEquals(guestOnly, cache.get())
        assertEquals(guestOnly, cache.get())
        assertEquals(1, repository.calls.size)

        cache().get() // a restart
        assertEquals(2, repository.calls.size)
    }

    @Test
    fun usesTheSavedCopyWhenLoadingFails() = runTest {
        cache().get()
        repository.providersResult = offline

        assertEquals(guestOnly, cache().get())
    }

    @Test
    fun failsWithoutASavedCopy() = runTest {
        repository.providersResult = offline

        assertEquals(offline, cache().get())
    }

    @Test
    fun triesAgainAfterAFailure() = runTest {
        val cache = cache()
        val success = repository.providersResult
        repository.providersResult = offline
        cache.get()

        repository.providersResult = success

        assertEquals(guestOnly, cache.get())
    }

    @Test
    fun storageProblemsAreIgnored() = runTest {
        storage.writeError = IllegalStateException("disk full")
        assertEquals(guestOnly, cache().get())

        storage.readError = IllegalStateException("locked")
        repository.providersResult = offline
        assertEquals(offline, cache().get())
    }
}