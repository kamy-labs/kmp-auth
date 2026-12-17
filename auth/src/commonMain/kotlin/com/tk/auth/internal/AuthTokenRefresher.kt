package com.tk.auth.internal

import com.tk.auth.ClientInfo
import com.tk.network.ApiClient
import com.tk.network.ApiResult
import com.tk.network.TokenRefresher
import com.tk.network.TokenSnapshot

/** Gets new tokens from the server. The network module decides when, and saves the result. */
internal class AuthTokenRefresher(
    private val identity: DeviceIdentity,
    private val client: ClientInfo,
    private val now: () -> Long,
) : TokenRefresher {
    override suspend fun refresh(current: TokenSnapshot, bareClient: ApiClient): ApiResult<TokenSnapshot> {
        val request = RefreshRequest(current.refreshToken, identity.deviceId(), client)
        return bareClient.authGroup().post<TokenResponse, RefreshRequest>("/refresh", request).map {
            TokenSnapshot(it.accessToken, it.refreshToken, it.expiresAtEpochMs(now()), current.generation)
        }
    }
}

/** Uses the device's clock at the moment the response arrives, so a wrong clock does no harm. */
internal fun TokenResponse.expiresAtEpochMs(receivedAtEpochMs: Long): Long =
    receivedAtEpochMs + expiresIn * 1_000