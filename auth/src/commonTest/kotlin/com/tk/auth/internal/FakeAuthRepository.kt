package com.tk.auth.internal

import com.tk.auth.Account
import com.tk.auth.Provider
import com.tk.network.ApiError
import com.tk.network.ApiResult
import kotlinx.coroutines.CompletableDeferred

/** Plays the server. Change a result to make a call fail. */
internal class FakeAuthRepository : AuthRepository {
    var providersResult: ApiResult<List<Provider>> =
        ApiResult.Success(listOf(Provider("guest", "device_secret")), 200)
    var challengeResult: ApiResult<ChallengeResponse>? = null
    var logoutResult: ApiResult<Unit> = ApiResult.Success(Unit, 204)
    var deleteResult: ApiResult<Unit> = ApiResult.Success(Unit, 204)

    /** When set, a login waits for it before answering. */
    var loginGate: CompletableDeferred<Unit>? = null

    /** Used once each, in this order. After that every login succeeds. */
    val loginResults = mutableListOf<ApiResult<TokenResponse>>()

    /** The names of the calls, in order. `wait` is [afterPendingCalls]. */
    val calls = mutableListOf<String>()
    val logins = mutableListOf<LoginRequest>()
    val logouts = mutableListOf<LogoutRequest>()
    private var challenges = 0

    override suspend fun providers(platform: String): ApiResult<List<Provider>> {
        calls += "providers"
        return providersResult
    }

    override suspend fun challenge(request: ChallengeRequest): ApiResult<ChallengeResponse> {
        calls += "challenge"
        challenges++
        return challengeResult ?: ApiResult.Success(ChallengeResponse("c$challenges", expiresIn = 300), 200)
    }

    override suspend fun login(request: LoginRequest): ApiResult<TokenResponse> {
        calls += "login"
        logins += request
        loginGate?.await()
        return loginResults.removeFirstOrNull() ?: ApiResult.Success(
            TokenResponse("access-1", expiresIn = 900, "refresh-1", Account("a1", linkedProviders = listOf("guest"))),
            200,
        )
    }

    override suspend fun logout(request: LogoutRequest): ApiResult<Unit> {
        calls += "logout"
        logouts += request
        return logoutResult
    }

    override suspend fun deleteAccount(): ApiResult<Unit> {
        calls += "delete"
        return deleteResult
    }

    override suspend fun <T> afterPendingCalls(block: suspend (AuthRepository) -> T): T {
        calls += "wait"
        return block(this)
    }
}

internal val offline = ApiResult.Failure(ApiError.Network(IllegalStateException("offline")))
