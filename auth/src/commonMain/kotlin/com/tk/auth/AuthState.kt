package com.tk.auth

/** Whether the user is signed in. */
public sealed interface AuthState {
    /** The saved session is still being read. Show the splash screen. */
    public data object Loading : AuthState
    public data object SignedOut : AuthState
    public data class SignedIn(val account: Account) : AuthState
}

/** Things that happen to the session without the app asking for them. */
public sealed interface SessionEvent {
    /** The server ended the session, for example after a login on another device. Show the login screen. */
    public data object Expired : SessionEvent
}