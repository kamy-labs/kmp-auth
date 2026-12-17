package com.tk.auth.internal

import com.tk.auth.AuthError
import com.tk.auth.AuthResult
import com.tk.network.ApiResult
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Ends the session: logout and account deletion. */
internal class LogoutFlow(
    private val repository: AuthRepository,
    private val store: SessionStore,
    private val identity: DeviceIdentity,
    /** Shared with [LoginFlow], so that a login and a logout never overlap. */
    private val mutex: Mutex,
    private val onLoggedOut: () -> Unit,
) {
    private val logoutsRunning = MutableStateFlow(0) // thread-safe; the session can end on another thread

    /** True while a logout runs. If the server ends the session meanwhile, that is not reported as expired. */
    val isLoggingOut: Boolean get() = logoutsRunning.value > 0

    /**
     * Signs out on this device, even if the server can't be reached.
     * A failure from the server means only that the server may not know about the logout.
     */
    suspend fun logout(): AuthResult<Unit> {
        logoutsRunning.update { it + 1 }
        val result = try {
            mutex.withLock {
                repository.afterPendingCalls { server ->
                    val session = store.load().session // read here: an earlier block may have changed it
                    val result = session?.let { server.logout(LogoutRequest(it.refreshToken)) }
                    ignoreStorageErrors { store.endSession() }
                    result?.toAuthResult() ?: AuthResult.Success(Unit)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) { // only store.load() throws; nothing was changed
            return AuthResult.Failure(AuthError.StorageFailed(e))
        } finally {
            logoutsRunning.update { it - 1 }
        }
        onLoggedOut()
        return result
    }

    /** Deletes the account on the server. Only if that works, the session and the guest secret are removed. */
    suspend fun deleteAccount(): AuthResult<Unit> = mutex.withLock {
        repository.afterPendingCalls { server ->
            val result = server.deleteAccount()
            if (result is ApiResult.Success) {
                ignoreStorageErrors { store.endSession() }
                ignoreStorageErrors { identity.forgetGuestSecret() }
                onLoggedOut()
            }
            result.toAuthResult()
        }
    }

    /**
     * A failed write is not reported: the store clears its memory first, so the user is signed out
     * until the app is closed, and the server has usually ended the saved session by then.
     */
    private inline fun ignoreStorageErrors(block: () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }
}
