package com.tk.auth.internal

import com.tk.auth.Provider
import com.tk.network.ApiResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest

class ProvidersCacheTest {
    private val repository = FakeAuthRepository()
    private val storage = FakeSecureStorage()
    private val guestOnly = ApiResult.Success(listOf(Provider("guest", "device_secret")), 200)
    private val empty = ApiResult.Success(emptyList<Provider>(), 200)
    private var now = 1_000_000_000L

    /** A new one that shares [storage] behaves like an app restart. */
    private fun cache(ttl: Duration = 90.minutes) =
        ProvidersCache(repository, storage, platform = "android", ttl = ttl, now = { now })

    private fun pass(time: Duration) {
        now += time.inWholeMilliseconds
    }

    @Test
    fun reusesTheListUntilItExpires() = runTest {
        val cache = cache()
        assertEquals(guestOnly, cache.get())

        pass(90.minutes - 1.minutes)
        assertEquals(guestOnly, cache.get())
        assertEquals(1, repository.calls.size)

        pass(1.minutes)
        assertEquals(guestOnly, cache.get())
        assertEquals(2, repository.calls.size)
    }

    @Test
    fun reusesTheListAfterARestart() = runTest {
        cache().get()

        pass(89.minutes)
        assertEquals(guestOnly, cache().get())
        assertEquals(1, repository.calls.size)

        pass(1.minutes)
        cache().get()
        assertEquals(2, repository.calls.size)
    }

    @Test
    fun theTtlCanBeChanged() = runTest {
        val cache = cache(ttl = 5.minutes)
        cache.get()

        pass(5.minutes)
        cache.get()

        assertEquals(2, repository.calls.size)
    }

    @Test
    fun aTtlOfZeroCachesNothing() = runTest {
        val cache = cache(ttl = Duration.ZERO)
        cache.get()
        cache.get()
        assertEquals(2, repository.calls.size)
        assertEquals(emptyMap(), storage.values)

        repository.providersResult = offline
        assertEquals(offline, cache.get())
    }

    @Test
    fun anEmptyListIsNotCached() = runTest {
        val cache = cache()
        repository.providersResult = empty
        assertEquals(empty, cache.get())
        assertEquals(emptyMap(), storage.values)

        repository.providersResult = guestOnly
        assertEquals(guestOnly, cache.get())
        assertEquals(2, repository.calls.size)
    }

    @Test
    fun aFailureIsNotCached() = runTest {
        val cache = cache()
        repository.providersResult = offline
        assertEquals(offline, cache.get())
        assertEquals(emptyMap(), storage.values)

        repository.providersResult = guestOnly
        assertEquals(guestOnly, cache.get())
    }

    @Test
    fun usesAnExpiredListWhenLoadingFails() = runTest {
        cache().get()
        pass(120.minutes)
        repository.providersResult = offline

        assertEquals(guestOnly, cache().get())
        assertEquals(2, repository.calls.size)
    }

    @Test
    fun asksAgainWhenTheClockWasSetBack() = runTest {
        val cache = cache()
        cache.get()

        pass(-(10.minutes))
        cache.get()

        assertEquals(2, repository.calls.size)
    }

    @Test
    fun callsAtTheSameTimeShareOneRequest() = runTest {
        val cache = cache()

        List(3) { async { cache.get() } }.awaitAll()

        assertEquals(1, repository.calls.size)
    }

    @Test
    fun aCopySavedByAnOlderVersionIsIgnored() = runTest {
        storage.values["providers"] = """[{"provider":"guest","credentialType":"device_secret"}]"""

        assertEquals(guestOnly, cache().get())
        assertEquals(1, repository.calls.size)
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
