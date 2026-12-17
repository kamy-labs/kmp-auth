package com.tk.auth.internal

import com.tk.auth.Provider
import com.tk.network.ApiClient
import com.tk.network.ApiResult
import com.tk.network.CallOptions
import com.tk.network.RetryPolicy

/** The server calls needed to sign in. An interface, so tests can replace the server. */
internal interface AuthRepository {
    suspend fun providers(platform: String): ApiResult<List<Provider>>
    suspend fun challenge(request: ChallengeRequest): ApiResult<ChallengeResponse>
    suspend fun login(request: LoginRequest): ApiResult<TokenResponse>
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
}

/** The auth endpoints. They are sent without an access token, unless a call asks for it. */
internal fun ApiClient.authGroup(): ApiClient = group("auth") {
    basePath = "/auth/v1"
    auth = false
}