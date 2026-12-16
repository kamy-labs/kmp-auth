package com.tk.auth.internal

import com.tk.auth.ClientInfo
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

// No default values here: the network module leaves out fields that equal their default.
// Not data classes, so that toString() can't print tokens or secrets.

@Serializable
internal class ChallengeRequest(
    val provider: String,
    val credentialType: String,
)

@Serializable
internal class LoginRequest(
    val provider: String,
    val credentialType: String,
    val challengeId: String,
    /** Differs per login method, for example `{ "secret": "..." }` for a guest. */
    val credential: JsonObject,
    val deviceId: String,
    val client: ClientInfo,
)

@Serializable
internal class LinkRequest(
    val provider: String,
    val credentialType: String,
    val challengeId: String,
    val credential: JsonObject,
    val deviceId: String,
    val client: ClientInfo,
    val refreshToken: String,
)

@Serializable
internal class RefreshRequest(
    val refreshToken: String,
    val deviceId: String,
    val client: ClientInfo,
)

@Serializable
internal class LogoutRequest(
    val refreshToken: String,
)