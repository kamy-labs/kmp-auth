package com.tk.auth.internal

import com.tk.auth.Provider
import com.tk.network.ApiClient
import com.tk.network.ApiResult
import com.tk.network.CallOptions
import com.tk.network.RetryPolicy

/** The server calls of the auth module. An interface, so tests can replace the server. */
internal interface AuthRepository {
    suspend fun providers(platform: String): ApiResult<List<Provider>>
    suspend fun challenge(request: ChallengeRequest): ApiResult<ChallengeResponse>
    suspend fun login(request: LoginRequest): ApiResult<TokenResponse>
    suspend fun logout(request: LogoutRequest): ApiResult<Unit>
    suspend fun deleteAccount(): ApiResult<Unit>

    /**
     * Refuses the app's new calls that need a token, waits for its important ones, then runs [block].
     * Inside [block], make the calls with the repository passed to it: the others are refused.
     */
    suspend fun <T> afterPendingCalls(block: suspend (AuthRepository) -> T): T
}

internal class RemoteAuthRepository(apiClient: ApiClient) : AuthRepository {
    private val api = apiClient.authGroup()

    override suspend fun providers(platform: String): ApiResult<List<Provider>> =
        api.get<ProvidersResponse>("/providers", mapOf("platform" to platform)).map { it.providers }

    override suspend fun challenge(request: ChallengeRequest): ApiResult<ChallengeResponse> =
        api.post("/challenge", request)

    /** Never retried: the server may accept a challenge only once. */
    override suspend fun login(request: LoginRequest): ApiResult<TokenResponse> =
        api.post("/login", request, CallOptions(retry = RetryPolicy.NONE))

    /** Tried twice at most: the tokens are cleared on this device anyway. */
    override suspend fun logout(request: LogoutRequest): ApiResult<Unit> =
        api.post("/logout", request, CallOptions(auth = true, retry = RetryPolicy(maxRetries = 1)))

    /** Never retried: the user decides whether to try again. */
    override suspend fun deleteAccount(): ApiResult<Unit> =
        api.delete("/account", CallOptions(auth = true, retry = RetryPolicy.NONE))

    override suspend fun <T> afterPendingCalls(block: suspend (AuthRepository) -> T): T =
        api.afterPendingCalls { letThrough -> block(RemoteAuthRepository(letThrough)) }
}

/** The auth endpoints. They are sent without an access token, unless a call asks for it. */
internal fun ApiClient.authGroup(): ApiClient = group("auth") {
    basePath = "/auth/v1"
    auth = false
}
