package com.tk.auth

import com.tk.network.ApiError

/** The outcome of a login or link. Failures are returned, not thrown. */
public sealed interface AuthResult<out T> {
    public data class Success<T>(val data: T) : AuthResult<T>
    public data class Failure(val error: AuthError) : AuthResult<Nothing>
}

public sealed interface AuthError {
    /** The server returned an error, or could not be reached. */
    public data class Api(val error: ApiError) : AuthError

    /** The server doesn't allow this provider on this platform. */
    public data class ProviderNotSupported(val provider: String) : AuthError

    /** The provider is not enabled in this build of the app. */
    public data class ProviderNotConfigured(val provider: String) : AuthError

    /** The user closed the sign-in screen. Show nothing. */
    public data object Cancelled : AuthError

    /** The provider's SDK failed or is set up wrongly. Show an error. */
    public data class ProviderFailed(val provider: String, val message: String?) : AuthError

    /** The sign-in took too long. The user has to start it again. */
    public data object ChallengeExpired : AuthError

    /** The one-time code has expired. The user has to request a new one. */
    public data object OtpExpired : AuthError

    /** Linking needs a signed-in user. */
    public data object NotSignedIn : AuthError

    /** The device's secure storage can't be used right now. */
    public data class StorageFailed(val cause: Throwable) : AuthError
}