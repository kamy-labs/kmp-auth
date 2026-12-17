package com.tk.auth.internal

import com.tk.auth.Account
import com.tk.auth.AuthError
import com.tk.auth.AuthResult
import com.tk.auth.ClientInfo
import com.tk.auth.LoginMethod
import com.tk.auth.Provider
import com.tk.network.ApiError
import com.tk.network.ApiResult
import com.tk.network.ErrorMatch
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The steps of a login. They are the same for every method; a [LoginStrategy] fills in the differences. */
internal class LoginFlow(
    private val repository: AuthRepository,
    private val providers: ProvidersCache,
    private val identity: DeviceIdentity,
    private val store: SessionStore,
    private val client: ClientInfo,
    /** The server's errors for an expired challenge. */
    private val challengeExpired: Set<ErrorMatch>,
    private val now: () -> Long,
    /** Shared with [LogoutFlow], so that a login and a logout never overlap. */
    private val mutex: Mutex = Mutex(),
) {
    private val guest = GuestStrategy(identity)

    /** Logins and logouts run one after another. */
    suspend fun login(method: LoginMethod): AuthResult<Account> = mutex.withLock {
        try {
            store.load() // a storage problem must show up before the server creates a session
            run(strategyFor(method))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) { // only the storage throws; server errors are returned
            AuthResult.Failure(AuthError.StorageFailed(e))
        }
    }

    private fun strategyFor(method: LoginMethod): LoginStrategy = when (method) {
        LoginMethod.Guest -> guest
    }

    private suspend fun run(strategy: LoginStrategy): AuthResult<Account> {
        val allowed = when (val result = providers.get()) {
            is ApiResult.Success -> result.data
            is ApiResult.Failure -> return result.toAuthResult()
        }
        if (Provider(strategy.provider, strategy.credentialType) !in allowed) {
            return AuthResult.Failure(AuthError.ProviderNotSupported(strategy.provider))
        }
        val result = signIn(strategy)
        val isExpired = result == AuthResult.Failure(AuthError.ChallengeExpired)
        return if (isExpired && strategy.retryExpiredChallenge) signIn(strategy) else result
    }

    private suspend fun signIn(strategy: LoginStrategy): AuthResult<Account> {
        val request = ChallengeRequest(strategy.provider, strategy.credentialType)
        val challenge = when (val result = repository.challenge(request)) {
            is ApiResult.Success -> result.data
            is ApiResult.Failure -> return result.toAuthResult()
        }
        val expiresAtEpochMs = now() + challenge.expiresIn * 1_000

        val credential = when (val result = strategy.credential(challenge.params?.nonce)) {
            is AuthResult.Success -> result.data
            is AuthResult.Failure -> return result
        }
        if (now() >= expiresAtEpochMs) return AuthResult.Failure(AuthError.ChallengeExpired)

        val login = LoginRequest(
            provider = strategy.provider,
            credentialType = strategy.credentialType,
            challengeId = challenge.challengeId,
            credential = credential,
            deviceId = identity.deviceId(),
            client = client,
        )
        return when (val result = repository.login(login)) {
            is ApiResult.Success -> startSession(result.data)
            is ApiResult.Failure -> AuthResult.Failure(
                if (isChallengeExpired(result.error)) AuthError.ChallengeExpired else AuthError.Api(result.error),
            )
        }
    }

    private suspend fun startSession(tokens: TokenResponse): AuthResult<Account> {
        val account = tokens.account ?: return AuthResult.Failure(
            AuthError.Api(ApiError.Serialization(IllegalStateException("The login response has no account"))),
        )
        val session = Session(tokens.accessToken, tokens.refreshToken, tokens.expiresAtEpochMs(now()), account)
        try {
            store.startSession(session)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Not saved, but the store keeps it in memory: the user is signed in until the app is closed.
        }
        return AuthResult.Success(account)
    }

    private fun isChallengeExpired(error: ApiError): Boolean =
        error is ApiError.Http &&
                challengeExpired.any { it.status == error.status && (it.code == null || it.code == error.code) }
}