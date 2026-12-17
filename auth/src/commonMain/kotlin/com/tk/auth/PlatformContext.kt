package com.tk.auth

import com.tk.auth.internal.SecureStorage

/**
 * What the auth module needs from the platform.
 * Create it with `PlatformContext(context)` on Android and `PlatformContext()` on iOS.
 */
public class PlatformContext internal constructor(
    /** Creates the storage for one server. [name] is different for each base URL. */
    internal val createStorage: (name: String) -> SecureStorage,
)