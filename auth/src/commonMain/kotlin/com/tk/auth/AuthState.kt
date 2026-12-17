package com.tk.auth

/** Whether the user is signed in. */
public sealed interface AuthState {
    /** The saved session is still being read. Show the splash screen. */
    public data object Loading : AuthState
    public data object SignedOut : AuthState
    public data class SignedIn(val account: Account) : AuthState
}

/** Changes to the session that other parts of the app may need to know about. */
public sealed interface SessionEvent {
    /** The server ended the session, for example after a login on another device. Show the login screen. */
    public data object Expired : SessionEvent

    /** The app logged out or deleted the account. Sent instead of [Expired] if the server ends the session meanwhile. */
    public data object LoggedOut : SessionEvent
}