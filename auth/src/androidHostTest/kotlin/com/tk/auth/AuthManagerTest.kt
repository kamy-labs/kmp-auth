package com.tk.auth

import com.tk.auth.internal.FakeSecureStorage
import com.tk.network.ApiError
import com.tk.network.ApiResult
import com.tk.network.CallOptions
import com.tk.network.ErrorMatch
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer

/** Runs the whole auth module against a web server on this computer. */
class AuthManagerTest {
    private val server = MockWebServer().apply { start() }
    private val storage = FakeSecureStorage()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val account = Account("a1", isNew = true, linkedProviders = listOf("guest"))

    private fun manager(settings: AuthConfigBuilder.() -> Unit = {}) = AuthManager(
        authConfig {
            baseUrl = server.url("/").toString()
            clientInfo = ClientInfo("android", "1.0.0")
            defaultHeaders = mapOf("X-Platform" to "android")
            challengeExpired = setOf(ErrorMatch(400, "EXPIRED"))
            settings()
        },
        storage,
        scope,
    )

    @AfterTest
    fun tearDown() {
        scope.cancel()
        server.close()
    }

    @Test
    fun startsSignedOut() = runBlocking {
        assertEquals(AuthState.SignedOut, manager().settledState())
    }

    @Test
    fun guestLoginSignsIn() = runBlocking {
        val manager = manager()
        respondToGuestLogin()

        assertEquals(AuthResult.Success(account), manager.login(LoginMethod.Guest))

        assertEquals(AuthState.SignedIn(account), manager.authState.value)
        assertEquals("access-1", manager.accessToken.value)
        val paths = List(3) { server.takeRequest().target }
        assertEquals(listOf("/auth/v1/providers?platform=android", "/auth/v1/challenge", "/auth/v1/login"), paths)
    }

    @Test
    fun providersAreCachedOnlyWhenAsked() = runBlocking {
        val providers = """{"providers":[{"provider":"guest","credentialType":"device_secret"}]}"""
        repeat(3) { respond(200, providers) }

        val uncached = manager()
        repeat(2) { uncached.getProviders() }
        assertEquals(2, server.requestCount)

        val cached = manager { providersCacheTtl = 90.minutes }
        repeat(2) { cached.getProviders() }
        assertEquals(3, server.requestCount)
    }

    @Test
    fun everyRequestCarriesTheHeaders() = runBlocking {
        val manager = manager()
        respondToGuestLogin()
        manager.login(LoginMethod.Guest)
        respond(200, "")

        manager.apiClient.get<Unit>("/orders")

        repeat(4) {
            val request = server.takeRequest()
            assertEquals(manager.deviceId(), request.headers["X-Device-Id"])
            assertEquals("android", request.headers["X-Platform"])
        }
    }

    @Test
    fun deviceIdHeaderCanBeLeftOut() = runBlocking {
        val manager = manager { deviceIdHeaderName = null }
        respond(200, "")

        manager.apiClient.get<Unit>("/orders")

        assertNull(server.takeRequest().headers["X-Device-Id"])
    }

    @Test
    fun appCallsSendTheAccessToken() = runBlocking {
        val manager = manager()
        respondToGuestLogin()
        manager.login(LoginMethod.Guest)
        repeat(3) { server.takeRequest() }
        respond(200, "")

        manager.apiClient.get<Unit>("/orders")

        assertEquals("Bearer access-1", server.takeRequest().headers["Authorization"])
    }

    @Test
    fun sessionSurvivesARestart() = runBlocking {
        respondToGuestLogin()
        manager().login(LoginMethod.Guest)

        assertEquals(AuthState.SignedIn(account), manager().settledState())
    }

    @Test
    fun rejectedRefreshEndsTheSession() = runBlocking {
        val manager = manager()
        respondToGuestLogin()
        manager.login(LoginMethod.Guest)
        val event = async(start = CoroutineStart.UNDISPATCHED) { manager.sessionEvents.first() }
        respond(401, "") // the app's call
        respond(401, "") // the refresh

        val result = manager.apiClient.get<Unit>("/orders", options = CallOptions(retry = null))

        assertEquals(ApiResult.Failure(ApiError.SessionExpired), result)
        assertEquals(SessionEvent.Expired, withTimeout(5_000) { event.await() })
        assertEquals(AuthState.SignedOut, manager.authState.value)
        assertNull(manager.accessToken.value)
    }

    @Test
    fun appCanAskForARefresh() = runBlocking {
        val manager = manager()
        respondToGuestLogin()
        manager.login(LoginMethod.Guest)
        respond(200, """{"accessToken":"access-2","expiresIn":900,"refreshToken":"refresh-2"}""")

        assertEquals(ApiResult.Success(Unit, 200), manager.requestTokenRefresh())

        assertEquals("access-2", manager.accessToken.value)
        assertEquals(AuthState.SignedIn(account), manager.authState.value)
    }

    @Test
    fun logoutSignsOut() = runBlocking {
        val manager = manager()
        respondToGuestLogin()
        manager.login(LoginMethod.Guest)
        repeat(3) { server.takeRequest() }
        val event = async(start = CoroutineStart.UNDISPATCHED) { manager.sessionEvents.first() }
        respond(204, "")

        assertEquals(AuthResult.Success(Unit), manager.logout())

        val request = server.takeRequest()
        assertEquals("/auth/v1/logout", request.target)
        assertEquals("Bearer access-1", request.headers["Authorization"])
        assertEquals(SessionEvent.LoggedOut, withTimeout(5_000) { event.await() })
        assertEquals(AuthState.SignedOut, manager.authState.value)
        assertNull(manager.accessToken.value)
    }

    @Test
    fun sessionEndedDuringALogoutIsReportedAsLoggedOut() = runBlocking {
        val manager = manager()
        respondToGuestLogin()
        manager.login(LoginMethod.Guest)
        val event = async(start = CoroutineStart.UNDISPATCHED) { manager.sessionEvents.first() }
        respond(401, "") // the logout
        respond(401, "") // the refresh

        assertEquals(AuthResult.Failure(AuthError.Api(ApiError.SessionExpired)), manager.logout())

        assertEquals(SessionEvent.LoggedOut, withTimeout(5_000) { event.await() }) // not Expired
        assertEquals(AuthState.SignedOut, manager.authState.value)
    }

    @Test
    fun deleteAccountSignsOut() = runBlocking {
        val manager = manager()
        respondToGuestLogin()
        manager.login(LoginMethod.Guest)
        repeat(3) { server.takeRequest() }
        respond(204, "")

        assertEquals(AuthResult.Success(Unit), manager.deleteAccount())

        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/auth/v1/account", request.target)
        assertEquals(AuthState.SignedOut, manager.authState.value)
    }

    @Test
    fun lockedStorageKeepsLoadingUntilItOpens() = runBlocking {
        storage.readError = IllegalStateException("locked")
        val manager = manager()

        delay(300)
        assertEquals(AuthState.Loading, manager.authState.value)

        storage.readError = null
        assertEquals(AuthState.SignedOut, manager.settledState())
    }

    private suspend fun AuthManager.settledState(): AuthState =
        withTimeout(5_000) { authState.first { it != AuthState.Loading } }

    private fun respondToGuestLogin() {
        respond(200, """{"providers":[{"provider":"guest","credentialType":"device_secret"}]}""")
        respond(200, """{"challengeId":"c1","expiresIn":300}""")
        respond(
            200,
            """
            {
              "accessToken": "access-1", "expiresIn": 900, "refreshToken": "refresh-1",
              "account": { "accountId": "a1", "isNew": true, "linkedProviders": ["guest"] }
            }
            """,
        )
    }

    private fun respond(status: Int, body: String) = server.enqueue(MockResponse(code = status, body = body))
}