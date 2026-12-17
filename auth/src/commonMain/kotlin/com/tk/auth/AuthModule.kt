package com.tk.auth

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Creates the [AuthManager]. */
@OptIn(ExperimentalAtomicApi::class)
public object AuthModule {
    private val managers = AtomicReference(emptyMap<String, Lazy<AuthManager>>())

    /**
     * Returns the [AuthManager] for [AuthConfig.baseUrl]. Does no I/O: the saved session is read in the background.
     *
     * Called again with the same base URL, it returns the same manager and ignores the new [config]:
     * two managers would both refresh the token, and the server would reject the second refresh.
     */
    public fun create(config: AuthConfig, platformContext: PlatformContext): AuthManager {
        val name = storageName(config.baseUrl)
        while (true) {
            val current = managers.load()
            current[name]?.let { return it.value }
            // Lazy, so that only the call that adds it creates the manager.
            val manager = lazy {
                AuthManager(
                    config = config,
                    storage = platformContext.createStorage(name),
                    scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
                )
            }
            if (managers.compareAndSet(current, current + (name to manager))) return manager.value
        }
    }
}

/** For example `https_api_example_com` for `https://api.example.com/`. Used as a file and Keychain name. */
internal fun storageName(baseUrl: String): String =
    baseUrl.trim().trimEnd('/').lowercase().replace(Regex("[^a-z0-9]+"), "_")