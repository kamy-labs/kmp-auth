package com.tk.auth.internal

import com.tk.auth.Account
import com.tk.auth.AuthError
import com.tk.auth.AuthResult
import com.tk.auth.ClientInfo
import com.tk.auth.LoginMethod
import com.tk.network.ApiError
import com.tk.network.ApiResult
import com.tk.network.ErrorMatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class LoginFlowTest {
    private val repository = FakeAuthRepository()
    private val storage = FakeSecureStorage()
    private val store = SessionStore(storage)
    private val identity = DeviceIdentity(storage)
    private val account = Account("a1", linkedProviders = listOf("guest"))
    private val flow = LoginFlow(
        repository = repository,
        providers = ProvidersCache(repository, storage, platform = "android", ttl = 90.minutes, now = { 1_000 }),
        identity = identity,
        store = store,
        client = ClientInfo("android", "1.0.0"),
        challengeExpired = setOf(ErrorMatch(400, "EXPIRED")),
        now = { 1_000 },
    )

    private fun failure(status: Int, code: String) = ApiResult.Failure(ApiError.Http(status, code, message = null))

    @Test
    fun guestLoginSavesTheSession() = runTest {
        val result = flow.login(LoginMethod.Guest)

        assertEquals(AuthResult.Success(account), result)
        assertEquals(listOf("providers", "challenge", "login"), repository.calls)
        val saved = SessionStore(storage).load().session
        assertEquals("access-1", saved?.accessToken)
        assertEquals("refresh-1", saved?.refreshToken)
        assertEquals(901_000, saved?.expiresAtEpochMs)
        assertEquals(account, saved?.account)
    }

    @Test
    fun guestLoginSendsTheDeviceSecret() = runTest {
        flow.login(LoginMethod.Guest)

        val request = repository.logins.single()
        assertEquals("guest", request.provider)
        assertEquals("device_secret", request.credentialType)
        assertEquals("c1", request.challengeId)
        assertEquals(identity.deviceId(), request.deviceId)
        assertEquals(buildJsonObject { put("secret", identity.guestSecret()) }, request.credential)
    }

    @Test
    fun methodTheServerDoesNotAllowIsNotTried() = runTest {
        repository.providersResult = ApiResult.Success(emptyList(), 200)

        val result = flow.login(LoginMethod.Guest)

        assertEquals(AuthResult.Failure(AuthError.ProviderNotSupported("guest")), result)
        assertEquals(listOf("providers"), repository.calls)
    }

    @Test
    fun failedCallsAreReturned() = runTest {
        val expected = AuthResult.Failure(AuthError.Api(offline.error))

        repository.providersResult = offline
        assertEquals(expected, flow.login(LoginMethod.Guest))

        repository.providersResult = FakeAuthRepository().providersResult
        repository.challengeResult = offline
        assertEquals(expected, flow.login(LoginMethod.Guest))

        repository.challengeResult = null
        repository.loginResults += offline
        assertEquals(expected, flow.login(LoginMethod.Guest))
        assertNull(store.snapshot())
    }

    @Test
    fun expiredChallengeIsReplacedOnce() = runTest {
        repository.loginResults += failure(400, "EXPIRED")

        assertEquals(AuthResult.Success(account), flow.login(LoginMethod.Guest))
        assertEquals(listOf("c1", "c2"), repository.logins.map { it.challengeId })
    }

    @Test
    fun challengeThatKeepsExpiringIsAnError() = runTest {
        repeat(2) { repository.loginResults += failure(400, "EXPIRED") }

        assertEquals(AuthResult.Failure(AuthError.ChallengeExpired), flow.login(LoginMethod.Guest))
        assertEquals(2, repository.logins.size)
    }

    @Test
    fun otherServerErrorsAreNotRepeated() = runTest {
        val error = failure(400, "OTHER")
        repository.loginResults += error

        assertEquals(AuthResult.Failure(AuthError.Api(error.error)), flow.login(LoginMethod.Guest))
        assertEquals(1, repository.logins.size)
    }

    @Test
    fun responseWithoutAccountIsAnError() = runTest {
        repository.loginResults += ApiResult.Success(TokenResponse("access-1", 900, "refresh-1"), 200)

        val error = assertIs<AuthResult.Failure>(flow.login(LoginMethod.Guest)).error

        assertIs<ApiError.Serialization>(assertIs<AuthError.Api>(error).error)
        assertNull(store.snapshot())
    }

    @Test
    fun unreadableStorageStopsTheLoginEarly() = runTest {
        storage.readError = IllegalStateException("locked")

        val error = assertIs<AuthResult.Failure>(flow.login(LoginMethod.Guest)).error

        assertIs<AuthError.StorageFailed>(error)
        assertEquals(emptyList(), repository.calls)
    }

    @Test
    fun loginWorksWhenTheSessionCantBeSaved() = runTest {
        identity.deviceId()
        identity.guestSecret()
        storage.writeError = IllegalStateException("disk full")

        assertEquals(AuthResult.Success(account), flow.login(LoginMethod.Guest))
        assertEquals("access-1", store.snapshot()?.accessToken)
    }

    @Test
    fun loginsRunOneAfterAnother() = runTest {
        List(2) { async { flow.login(LoginMethod.Guest) } }.awaitAll()

        assertEquals(listOf("providers", "challenge", "login", "challenge", "login"), repository.calls)
    }
}