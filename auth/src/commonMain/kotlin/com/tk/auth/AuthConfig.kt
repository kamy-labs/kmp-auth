package com.tk.auth

import com.tk.network.AuthErrorRules
import com.tk.network.ErrorMatch
import com.tk.network.RetryPolicy
import com.tk.network.ScopedHeaderProvider
import com.tk.network.ScopedRetryPolicy
import kotlin.time.Duration

/** Everything the auth module needs from the app. Create it with [authConfig]. */
public class AuthConfig internal constructor(
    public val baseUrl: String,
    public val clientInfo: ClientInfo,
    public val defaultHeaders: Map<String, String>,
    public val headerProviders: List<ScopedHeaderProvider>,
    public val deviceIdHeaderName: String?,
    public val retryPolicy: RetryPolicy,
    public val retryRules: List<ScopedRetryPolicy>,
    public val requestTimeoutMs: Long,
    public val authErrorRules: AuthErrorRules,
    public val challengeExpired: Set<ErrorMatch>,
    public val providersCacheTtl: Duration,
    public val enableLogging: Boolean,
)

public class AuthConfigBuilder internal constructor() {
    /** Required, for example `https://api.example.com`. */
    public var baseUrl: String = ""
    /** Required. Sent with every login, link and token refresh. */
    public var clientInfo: ClientInfo? = null
    /** Fixed headers sent with every request, for example the platform and app version. */
    public var defaultHeaders: Map<String, String> = emptyMap()
    /** Headers whose values can change, such as the language. */
    public var headerProviders: List<ScopedHeaderProvider> = emptyList()
    /** The header that carries the device ID on every request. Null leaves it out. */
    public var deviceIdHeaderName: String? = "X-Device-Id"
    /** Used by every call that has no retry policy of its own. Login and refresh are never retried. */
    public var retryPolicy: RetryPolicy = RetryPolicy(maxRetries = 2)
    /** Retry policies for some API groups. The auth module's own calls are in the group `"auth"`. */
    public var retryRules: List<ScopedRetryPolicy> = emptyList()
    /** Time limit for each try, from connecting to reading the whole response. */
    public var requestTimeoutMs: Long = 15_000
    /** Which error responses mean that the token or the session has expired. */
    public var authErrorRules: AuthErrorRules = AuthErrorRules()
    /** The server's errors for an expired sign-in challenge. A guest login then starts again once. */
    public var challengeExpired: Set<ErrorMatch> = emptySet()
    /**
     * How long the allowed ways to sign in are reused, also after an app restart, before the server is asked again.
     * Zero, the default, caches nothing. No other response is ever cached.
     */
    public var providersCacheTtl: Duration = Duration.ZERO
    /** Logs URLs and headers, never bodies. Turn on in debug builds only. */
    public var enableLogging: Boolean = false

    internal fun build(): AuthConfig {
        val clientInfo = requireNotNull(clientInfo) { "authConfig: clientInfo is required" }
        require(deviceIdHeaderName?.isNotBlank() ?: true) { "authConfig: deviceIdHeaderName can't be blank" }
        require(!providersCacheTtl.isNegative()) { "authConfig: providersCacheTtl can't be negative" }
        return AuthConfig(
            baseUrl,
            clientInfo,
            defaultHeaders.toMap(),
            headerProviders.toList(),
            deviceIdHeaderName,
            retryPolicy,
            retryRules.toList(),
            requestTimeoutMs,
            authErrorRules,
            challengeExpired.toSet(),
            providersCacheTtl,
            enableLogging,
        )
    }
}

public fun authConfig(block: AuthConfigBuilder.() -> Unit): AuthConfig =
    AuthConfigBuilder().apply(block).build()