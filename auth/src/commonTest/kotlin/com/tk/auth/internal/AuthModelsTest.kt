package com.tk.auth.internal

import com.tk.auth.Account
import com.tk.auth.ClientInfo
import com.tk.auth.Provider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class AuthModelsTest {
    // The same settings as in the network module.
    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    private val client = ClientInfo(platform = "android", appVersion = "1.0.0")
    private val credential = buildJsonObject { put("secret", "test-secret") }

    @Test
    fun readsProviders() {
        val response = json.decodeFromString<ProvidersResponse>(
            """{"providers":[{"provider":"guest","credentialType":"device_secret"}]}""",
        )

        assertEquals(listOf(Provider("guest", "device_secret")), response.providers)
    }

    @Test
    fun readsGuestChallengeWithoutNonce() {
        val response = json.decodeFromString<ChallengeResponse>("""{"challengeId":"c1","expiresIn":300}""")

        assertEquals("c1", response.challengeId)
        assertEquals(300, response.expiresIn)
        assertNull(response.params?.nonce)
    }

    @Test
    fun readsSocialChallengeWithNonce() {
        val response = json.decodeFromString<ChallengeResponse>(
            """{"challengeId":"c1","expiresIn":300,"params":{"nonce":"n1"}}""",
        )

        assertEquals("n1", response.params?.nonce)
    }

    @Test
    fun readsLoginResponse() {
        val response = json.decodeFromString<TokenResponse>(
            """
            {
              "accessToken": "access-1", "tokenType": "Bearer", "expiresIn": 900,
              "refreshToken": "refresh-1", "refreshExpiresIn": 2592000,
              "account": { "accountId": "a1", "isNew": true, "linkedProviders": ["guest"] },
              "merged": false
            }
            """,
        )

        assertEquals("access-1", response.accessToken)
        assertEquals(900, response.expiresIn)
        assertEquals("refresh-1", response.refreshToken)
        assertEquals(Account("a1", isNew = true, linkedProviders = listOf("guest")), response.account)
        assertEquals(false, response.merged)
    }

    @Test
    fun readsRefreshResponseWithoutAccount() {
        val response = json.decodeFromString<TokenResponse>(
            """{"accessToken":"access-2","expiresIn":900,"refreshToken":"refresh-2"}""",
        )

        assertNull(response.account)
        assertNull(response.merged)
    }

    @Test
    fun writesChallengeRequest() = assertJson(
        """{"provider":"guest","credentialType":"device_secret"}""",
        json.encodeToString(ChallengeRequest("guest", "device_secret")),
    )

    @Test
    fun writesLoginRequest() = assertJson(
        """
        {
          "provider": "guest", "credentialType": "device_secret", "challengeId": "c1",
          "credential": { "secret": "test-secret" }, "deviceId": "d1",
          "client": { "platform": "android", "appVersion": "1.0.0" }
        }
        """,
        json.encodeToString(LoginRequest("guest", "device_secret", "c1", credential, "d1", client)),
    )

    @Test
    fun writesLinkRequest() = assertJson(
        """
        {
          "provider": "google", "credentialType": "id_token", "challengeId": "c1",
          "credential": { "idToken": "test-id-token" }, "deviceId": "d1",
          "client": { "platform": "android", "appVersion": "1.0.0" },
          "refreshToken": "refresh-1"
        }
        """,
        json.encodeToString(
            LinkRequest(
                provider = "google",
                credentialType = "id_token",
                challengeId = "c1",
                credential = buildJsonObject { put("idToken", "test-id-token") },
                deviceId = "d1",
                client = client,
                refreshToken = "refresh-1",
            ),
        ),
    )

    @Test
    fun writesRefreshAndLogoutRequests() {
        assertJson(
            """
            {
              "refreshToken": "refresh-1", "deviceId": "d1",
              "client": { "platform": "android", "appVersion": "1.0.0" }
            }
            """,
            json.encodeToString(RefreshRequest("refresh-1", "d1", client)),
        )
        assertJson("""{"refreshToken":"refresh-1"}""", json.encodeToString(LogoutRequest("refresh-1")))
    }

    @Test
    fun toStringHidesTokensAndSecrets() {
        val response = TokenResponse(accessToken = "access-1", expiresIn = 900, refreshToken = "refresh-1")
        val request = LoginRequest("guest", "device_secret", "c1", credential, "d1", client)

        assertFalse("access-1" in response.toString())
        assertFalse("refresh-1" in response.toString())
        assertFalse("test-secret" in request.toString())
    }

    /** Compares the content, not the order or spaces. */
    private fun assertJson(expected: String, actual: String) =
        assertEquals(json.parseToJsonElement(expected), json.parseToJsonElement(actual))
}