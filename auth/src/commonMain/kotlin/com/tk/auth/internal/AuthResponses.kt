package com.tk.auth.internal

import com.tk.auth.Account
import com.tk.auth.Provider
import kotlinx.serialization.Serializable

@Serializable
internal class ProvidersResponse(
    val providers: List<Provider>,
)

@Serializable
internal class ChallengeResponse(
    val challengeId: String,
    /** In seconds. */
    val expiresIn: Long,
    val params: ChallengeParams? = null,
)

@Serializable
internal class ChallengeParams(
    /** Missing for a guest. */
    val nonce: String? = null,
)

/** The answer to a login, link or refresh. Not a data class, so that toString() can't print the tokens. */
@Serializable
internal class TokenResponse(
    val accessToken: String,
    /** In seconds. */
    val expiresIn: Long,
    val refreshToken: String,
    /** Missing after a refresh. */
    val account: Account? = null,
    /** Missing after a refresh. */
    val merged: Boolean? = null,
)