package com.tk.auth

import com.tk.auth.internal.AuthTokenRefresher
import com.tk.auth.internal.DeviceIdentity
import com.tk.auth.internal.LoginFlow
import com.tk.auth.internal.LogoutFlow
import com.tk.auth.internal.ProvidersCache
import com.tk.auth.internal.RemoteAuthRepository
import com.tk.auth.internal.SecureStorage
import com.tk.auth.internal.SessionStore
import com.tk.network.ApiClient
import com.tk.network.ApiResult
import com.tk.network.HeaderProvider
import com.tk.network.ScopedHeaderProvider
import com.tk.network.networkConfig
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/** Signs the user in and keeps the session. Create one for the life of the app. */
public class AuthManager internal constructor(
    config: AuthConfig,
    storage: SecureStorage,
    scope: CoroutineScope,
    now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val store = SessionStore(storage)
    private val identity = DeviceIdentity(storage)
    private val events = MutableSharedFlow<SessionEvent>(extraBufferCapacity = 8)

    /** For the app's other APIs. It sends the access token and refreshes it when needed. */
    public val apiClient: ApiClient = ApiClient(
        networkConfig {
            baseUrl = config.baseUrl
            defaultHeaders = config.defaultHeaders
            headerProviders = config.headerProviders + listOfNotNull(
                config.deviceIdHeaderName?.let { name ->
                    ScopedHeaderProvider(provider = HeaderProvider { mapOf(name to identity.deviceId()) })
                },
            )
            retryPolicy = config.retryPolicy
            retryRules = config.retryRules
            requestTimeoutMs = config.requestTimeoutMs
            authErrorRules = config.authErrorRules
            enableLogging = config.enableLogging
            tokenStore = store
            tokenRefresher = AuthTokenRefresher(identity, config.clientInfo, now)
            // During a logout, the app gets LoggedOut instead.
            onSessionExpired = { if (!logoutFlow.isLoggingOut) events.tryEmit(SessionEvent.Expired) }
        },
    )

    private val repository = RemoteAuthRepository(apiClient)
    private val providers = ProvidersCache(
        repository = repository,
        storage = storage,
        platform = config.clientInfo.platform,
        ttl = config.providersCacheTtl,
        now = now,
    )
    private val sessionChanges = Mutex()
    private val loginFlow = LoginFlow(
        repository = repository,
        providers = providers,
        identity = identity,
        store = store,
        client = config.clientInfo,
        challengeExpired = config.challengeExpired,
        now = now,
        mutex = sessionChanges,
    )
    private val logoutFlow = LogoutFlow(
        repository = repository,
        store = store,
        identity = identity,
        mutex = sessionChanges,
        onLoggedOut = { events.tryEmit(SessionEvent.LoggedOut) },
    )

    public val authState: StateFlow<AuthState> = store.record
        .map { record ->
            when (val session = record?.session) {
                null if record == null -> AuthState.Loading
                null -> AuthState.SignedOut
                else -> AuthState.SignedIn(session.account)
            }
        }
        .stateIn(scope, SharingStarted.Eagerly, AuthState.Loading)

    /** For the rare API that can't use [apiClient]. Null when signed out. */
    public val accessToken: StateFlow<String?> = store.record
        .map { it?.session?.accessToken }
        .stateIn(scope, SharingStarted.Eagerly, null)

    public val sessionEvents: SharedFlow<SessionEvent> = events.asSharedFlow()

    init {
        scope.launch { loadSavedSession() }
    }

    /** Created on first use and kept until the app is uninstalled. */
    public suspend fun deviceId(): String = identity.deviceId()

    /** The ways to sign in that the server allows on this platform. Cached for [AuthConfig.providersCacheTtl]. */
    public suspend fun getProviders(): ApiResult<List<Provider>> = providers.get()

    /** Signs in and saves the session. A session that is already there is replaced. */
    public suspend fun login(method: LoginMethod): AuthResult<Account> = loginFlow.login(method)

    /**
     * Signs out on this device, even if the server can't be reached; a failure means only that the server
     * may not know. Waits for running calls marked `finishBeforeLogout` first, up to 10 seconds.
     */
    public suspend fun logout(): AuthResult<Unit> = logoutFlow.logout()

    /** Deletes the account on the server, then signs out. Nothing changes on this device if that fails. */
    public suspend fun deleteAccount(): AuthResult<Unit> = logoutFlow.deleteAccount()

    /** Gets new tokens now, even if the current ones are still valid. */
    public suspend fun requestTokenRefresh(): ApiResult<Unit> = apiClient.refreshToken()

    /** Tries again until it works: storage can be locked for a while, for example before the first unlock. */
    private suspend fun loadSavedSession() {
        while (true) {
            try {
                store.load()
                return
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                delay(1_000)
            }
        }
    }
}