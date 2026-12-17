package com.tk.auth

import android.content.Context
import com.tk.auth.internal.androidSecureStorage

/** Keeps only the application context, so no Activity is leaked. */
public fun PlatformContext(context: Context): PlatformContext {
    val appContext = context.applicationContext
    return PlatformContext { name -> androidSecureStorage(appContext, name) }
}