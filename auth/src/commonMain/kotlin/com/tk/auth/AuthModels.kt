package com.tk.auth

import kotlinx.serialization.Serializable

/** The signed-in account. */
@Serializable
public data class Account(
    val accountId: String,
    /** True if this login created the account. */
    val isNew: Boolean = false,
    /** For example `guest` or `google`. */
    val linkedProviders: List<String> = emptyList(),
)

/** Describes the app to the server. Sent with every login, link and token refresh. */
@Serializable
public data class ClientInfo(
    /** `android` or `ios`. */
    val platform: String,
    val appVersion: String,
)

/** A way to sign in that the server allows on this platform. */
@Serializable
public data class Provider(
    val provider: String,
    val credentialType: String,
)