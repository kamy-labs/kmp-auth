package com.tk.auth.internal

import com.tk.auth.AuthResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The parts of a login that differ per method. */
internal interface LoginStrategy {
    val provider: String
    val credentialType: String

    /** Whether an expired challenge can be replaced without asking the user to sign in again. */
    val retryExpiredChallenge: Boolean

    /** The `credential` field of the login request. [nonce] comes from the challenge. */
    suspend fun credential(nonce: String?): AuthResult<JsonObject>
}

internal class GuestStrategy(private val identity: DeviceIdentity) : LoginStrategy {
    override val provider = "guest"
    override val credentialType = "device_secret"
    override val retryExpiredChallenge = true

    override suspend fun credential(nonce: String?): AuthResult<JsonObject> {
        val secret = identity.guestSecret()
        return AuthResult.Success(buildJsonObject { put("secret", secret) })
    }
}