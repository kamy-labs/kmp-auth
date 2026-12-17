package com.tk.auth.internal

import com.tk.auth.Account
import com.tk.auth.ClientInfo
import com.tk.auth.Provider
import com.tk.network.ApiClient
import com.tk.network.ApiError
import com.tk.network.ApiResult
import com.tk.network.RetryPolicy
import com.tk.network.networkConfig
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest

/** Runs the real network module against a web server on this computer. */
class AuthServerTest {
    private val server = MockWebServer()
    private val storage = FakeSecureStorage()
    private val store = SessionStore(storage)
    private val identity = DeviceIdentity(storage)
    private val client = ClientInfo(platform = "android", appVersion = "1.0.0")
    private var sessionsExpired = 0

    private lateinit var apiClient: ApiClient
    private lateinit var repository: AuthRepository

    @BeforeTest
    fun setUp() {
        server.start()
        apiClient = ApiClient(
            networkConfig {
                baseUrl = server.url("/").toString()
                retryPolicy = RetryPolicy(maxRetries = 1, initialDelayMs = 0)
                tokenStore = store
                tokenRefresher = AuthTokenRefresher(identity, client, now = { NOW })
                onSessionExpired = { sessionsExpired++ }
            },
        )
        repository = RemoteAuthRepository(apiClient)
    }

    @AfterTest
    fun tearDown() = server.close()

    @Test
    fun loadsProviders() = runBlocking {
        respond(200, """{"providers":[{"provider":"guest","credentialType":"device_secret"}]}""")

        val result = repository.providers("android")

        assertEquals(ApiResult.Success(listOf(Provider("guest", "device_secret")), 200), result)
        assertEquals("GET /auth/v1/providers?platform=android", server.takeRequest().line)
    }

    @Test
    fun requestsAChallenge() = runBlocking {
        respond(200, """{"challengeId":"c1","expiresIn":300}""")

        val result = repository.challenge(ChallengeRequest("guest", "device_secret"))

        assertEquals("c1", assertIs<ApiResult.Success<ChallengeResponse>>(result).data.challengeId)
        val request = server.takeRequest()
        assertEquals("POST /auth/v1/challenge", request.line)
        assertJson("""{"provider":"guest","credentialType":"device_secret"}""", request)
    }

    @Test
    fun loginSendsNoAccessToken() = runBlocking {
        startSession(expiresAtEpochMs = Long.MAX_VALUE)
        respond(200, TOKENS)

        val result = repository.login(loginRequest())

        assertEquals("access-2", assertIs<ApiResult.Success<TokenResponse>>(result).data.accessToken)
        val request = server.takeRequest()
        assertEquals("POST /auth/v1/login", request.line)
        assertNull(request.headers["Authorization"])
    }

    @Test
    fun loginIsNotRetried() = runBlocking {
        respond(503, "")

        val result = repository.login(loginRequest())

        assertEquals(503, assertIs<ApiError.Http>(assertIs<ApiResult.Failure>(result).error).status)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun expiredTokenIsRefreshedAndSaved() = runBlocking {
        startSession(expiresAtEpochMs = 0)
        respond(200, TOKENS)
        respond(200, "")

        assertIs<ApiResult.Success<Unit>>(apiClient.get<Unit>("/orders"))

        val refresh = server.takeRequest()
        assertEquals("POST /auth/v1/refresh", refresh.line)
        assertNull(refresh.headers["Authorization"])
        assertJson(
            """
            {
              "refreshToken": "refresh-1", "deviceId": "${identity.deviceId()}",
              "client": { "platform": "android", "appVersion": "1.0.0" }
            }
            """,
            refresh,
        )
        assertEquals("Bearer access-2", server.takeRequest().headers["Authorization"])

        val saved = SessionStore(storage).load().session
        assertEquals("refresh-2", saved?.refreshToken)
        assertEquals(NOW + 900_000, saved?.expiresAtEpochMs)
        assertEquals(ACCOUNT, saved?.account)
    }

    @Test
    fun rejectedRefreshEndsTheSession() = runBlocking {
        startSession(expiresAtEpochMs = 0)
        respond(401, """{"error":{"code":"ANY_CODE","message":"Rejected"}}""")

        val result = apiClient.get<Unit>("/orders")

        assertEquals(ApiResult.Failure(ApiError.SessionExpired), result)
        assertNull(store.snapshot())
        assertEquals(1, sessionsExpired)
    }

    @Test
    fun serverErrorDuringRefreshKeepsTheSession() = runBlocking {
        startSession(expiresAtEpochMs = 0)
        respond(503, "")

        assertIs<ApiResult.Failure>(apiClient.get<Unit>("/orders"))

        assertEquals("refresh-1", store.snapshot()?.refreshToken)
        assertEquals(1, server.requestCount) // a refresh is never repeated
        assertEquals(0, sessionsExpired)
    }

    @Test
    fun logoutSendsBothTokens() = runBlocking {
        startSession(expiresAtEpochMs = Long.MAX_VALUE)
        respond(204, "")

        val result = repository.afterPendingCalls { it.logout(LogoutRequest("refresh-1")) }

        assertEquals(ApiResult.Success(Unit, 204), result)
        val request = server.takeRequest()
        assertEquals("POST /auth/v1/logout", request.line)
        assertEquals("Bearer access-1", request.headers["Authorization"])
        assertJson("""{"refreshToken":"refresh-1"}""", request)
    }

    @Test
    fun logoutIsTriedTwice() = runBlocking {
        startSession(expiresAtEpochMs = Long.MAX_VALUE)
        respond(503, "")
        respond(204, "")

        val result = repository.afterPendingCalls { it.logout(LogoutRequest("refresh-1")) }

        assertEquals(ApiResult.Success(Unit, 204), result)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun deleteAccountSendsTheAccessToken() = runBlocking {
        startSession(expiresAtEpochMs = Long.MAX_VALUE)
        respond(204, "")

        val result = repository.afterPendingCalls { it.deleteAccount() }

        assertEquals(ApiResult.Success(Unit, 204), result)
        val request = server.takeRequest()
        assertEquals("DELETE /auth/v1/account", request.line)
        assertEquals("Bearer access-1", request.headers["Authorization"])
    }

    @Test
    fun deleteAccountIsNotRetried() = runBlocking {
        startSession(expiresAtEpochMs = Long.MAX_VALUE)
        respond(503, "")

        val result = repository.afterPendingCalls { it.deleteAccount() }

        assertEquals(503, assertIs<ApiError.Http>(assertIs<ApiResult.Failure>(result).error).status)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun appCallsAreRefusedDuringALogout() = runBlocking {
        startSession(expiresAtEpochMs = Long.MAX_VALUE)
        respond(204, "")

        repository.afterPendingCalls { server ->
            assertEquals(ApiResult.Failure(ApiError.SessionChanging), apiClient.get<Unit>("/orders"))
            server.logout(LogoutRequest("refresh-1"))
        }

        assertEquals(1, server.requestCount) // only the logout
    }

    private suspend fun startSession(expiresAtEpochMs: Long) =
        store.startSession(Session("access-1", "refresh-1", expiresAtEpochMs, ACCOUNT))

    private fun loginRequest() = LoginRequest(
        provider = "guest",
        credentialType = "device_secret",
        challengeId = "c1",
        credential = buildJsonObject { put("secret", "test-secret") },
        deviceId = "d1",
        client = client,
    )

    private fun respond(status: Int, body: String) = server.enqueue(MockResponse(code = status, body = body))

    private val RecordedRequest.line get() = "$method $target"

    /** Compares the content, not the order or spaces. */
    private fun assertJson(expected: String, request: RecordedRequest) =
        assertEquals(Json.parseToJsonElement(expected), Json.parseToJsonElement(request.body!!.utf8()))

    private companion object {
        /** Far in the future, so that refreshed tokens are still valid. */
        const val NOW = 4_000_000_000_000
        val ACCOUNT = Account("a1", linkedProviders = listOf("guest"))
        const val TOKENS = """{"accessToken":"access-2","expiresIn":900,"refreshToken":"refresh-2"}"""
    }
}