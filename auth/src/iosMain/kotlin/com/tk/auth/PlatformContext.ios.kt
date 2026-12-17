package com.tk.auth

import com.tk.auth.internal.KeychainStorage

public fun PlatformContext(): PlatformContext =
    PlatformContext { name -> KeychainStorage(service = "com.tk.auth.$name") }