package com.tk.auth

/** How the user signs in. */
public sealed interface LoginMethod {
    /** An account without sign-up that belongs to this installation of the app. */
    public data object Guest : LoginMethod
}