package com.tk.auth.internal

import com.tk.auth.Account
import com.tk.auth.AuthError
import com.tk.auth.AuthResult
import com.tk.auth.ClientInfo
import com.tk.auth.LoginMethod
import com.tk.network.ErrorMatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class) // runCurrent
class LogoutFlowTest {
    private val repository = FakeAuthRepository()
    private val storage = FakeSecureStorage()
    private val store = SessionStore(storage)
    private val identity = DeviceIdentity(storage)
    private val mutex = Mutex()
    private var loggedOut = 0

    private val flow = LogoutFlow(repository, store, identity, mutex, onLoggedOut = { loggedOut++ })

    private val loginFlow = LoginFlow(
        repository = repository,
        providers = ProvidersCache(repository, storage, platform = "android", ttl = Duration.ZERO, now = { 1_000 }),
        identity = identity,
        store = store,
        client = ClientInfo("android", "1.0.0"),
        challengeExpired = setOf(ErrorMatch(400, "EXPIRED")),
        now = { 1_000 },
        mutex = mutex,
    )

    private suspend fun signIn() =
        store.startSession(Session("access-1", "refresh-1", expiresAtEpochMs = 0, Account("a1")))

    @Test
    fun logoutSendsTheRefreshTokenAndSignsOut() = runTest {
        signIn()

        assertEquals(AuthResult.Success(Unit), flow.logout())

        assertEquals(listOf("wait", "logout"), repository.calls)
        assertEquals("refresh-1", repository.logouts.single().refreshToken)
        assertNull(store.load().session)
        assertNull(SessionStore(storage).load().session) // also after a restart
        assertEquals(1, loggedOut)
    }

    @Test
    fun logoutSignsOutEvenIfTheServerFails() = runTest {
        signIn()
        repository.logoutResult = offline

        assertEquals(AuthResult.Failure(AuthError.Api(offline.error)), flow.logout())

        assertNull(store.load().session)
        assertEquals(1, loggedOut)
    }

    @Test
    fun logoutWhenSignedOutSkipsTheServer() = runTest {
        assertEquals(AuthResult.Success(Unit), flow.logout())

        assertEquals(listOf("wait"), repository.calls)
        assertEquals(1, loggedOut)
    }

    @Test
    fun logoutRaisesTheGeneration() = runTest {
        signIn()
        val before = store.load().generation

        flow.logout()

        assertEquals(before + 1, store.load().generation)
    }

    @Test
    fun logoutKeepsTheDeviceValues() = runTest {
        val deviceId = identity.deviceId()
        val secret = identity.guestSecret()
        signIn()

        flow.logout()

        val restarted = DeviceIdentity(storage)
        assertEquals(deviceId, restarted.deviceId())
        assertEquals(secret, restarted.guestSecret())
    }

    @Test
    fun logoutWorksWhenTheStorageCantBeWritten() = runTest {
        signIn()
        storage.writeError = IllegalStateException("full")

        assertEquals(AuthResult.Success(Unit), flow.logout())

        assertNull(store.load().session) // until the app is closed
        assertEquals(1, loggedOut)
    }

    @Test
    fun unreadableStorageStopsTheLogout() = runTest {
        storage.readError = IllegalStateException("locked")

        assertIs<AuthError.StorageFailed>(assertIs<AuthResult.Failure>(flow.logout()).error)

        assertEquals(listOf("wait"), repository.calls)
        assertEquals(0, loggedOut)
        assertEquals(false, flow.isLoggingOut)
    }

    @Test
    fun logoutWaitsForARunningLogin() = runTest {
        repository.loginGate = CompletableDeferred()
        val login = async { loginFlow.login(LoginMethod.Guest) }
        runCurrent() // the login is waiting for the server
        val logout = async { flow.logout() }
        runCurrent()
        assertEquals(true, flow.isLoggingOut)
        assertEquals(false, "logout" in repository.calls)

        repository.loginGate?.complete(Unit)
        login.await()
        logout.await()

        assertEquals(listOf("providers", "challenge", "login", "wait", "logout"), repository.calls)
        assertNull(store.load().session)
        assertEquals(false, flow.isLoggingOut)
    }

    @Test
    fun deleteAccountRemovesTheSessionAndTheGuestSecret() = runTest {
        val deviceId = identity.deviceId()
        val secret = identity.guestSecret()
        signIn()

        assertEquals(AuthResult.Success(Unit), flow.deleteAccount())

        assertEquals(listOf("wait", "delete"), repository.calls)
        assertNull(SessionStore(storage).load().session)
        assertNotEquals(secret, identity.guestSecret())
        assertEquals(deviceId, DeviceIdentity(storage).deviceId())
        assertEquals(1, loggedOut)
    }

    @Test
    fun failedDeletionChangesNothing() = runTest {
        val secret = identity.guestSecret()
        signIn()
        repository.deleteResult = offline

        assertEquals(AuthResult.Failure(AuthError.Api(offline.error)), flow.deleteAccount())

        assertEquals("refresh-1", store.load().session?.refreshToken)
        assertEquals(secret, DeviceIdentity(storage).guestSecret())
        assertEquals(0, loggedOut)
    }
}
