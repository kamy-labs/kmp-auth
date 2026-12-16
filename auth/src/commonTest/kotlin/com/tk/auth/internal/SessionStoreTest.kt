package com.tk.auth.internal

import com.tk.auth.Account
import com.tk.network.TokenSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

class SessionStoreTest {
    private val storage = FakeSecureStorage()
    private val store = SessionStore(storage)

    private fun session(name: String) = Session("access-$name", "refresh-$name", 1_000, Account("account-$name"))

    private fun tokens(name: String, generation: Long) =
        TokenSnapshot("access-$name", "refresh-$name", 2_000, generation)

    @Test
    fun startsSignedOut() = runTest {
        assertNull(store.record.value) // not read yet
        assertNull(store.snapshot())
        assertNotNull(store.record.value)
    }

    @Test
    fun sessionSurvivesARestart() = runTest {
        store.startSession(session("a"))

        val restarted = SessionStore(storage)

        assertEquals(TokenSnapshot("access-a", "refresh-a", 1_000, generation = 1), restarted.snapshot())
        assertEquals(Account("account-a"), restarted.record.value?.session?.account)
    }

    @Test
    fun refreshKeepsTheAccountAndGeneration() = runTest {
        store.startSession(session("a"))

        assertTrue(store.replace(expectedGeneration = 1, tokens("new", generation = 1)))

        assertEquals(tokens("new", generation = 1), store.snapshot())
        assertEquals(Account("account-a"), store.record.value?.session?.account)
        assertEquals(tokens("new", generation = 1), SessionStore(storage).snapshot())
    }

    @Test
    fun lateRefreshCantReplaceANewerSession() = runTest {
        store.startSession(session("a"))
        store.startSession(session("b"))

        assertFalse(store.replace(expectedGeneration = 1, tokens("late", generation = 1)))
        assertEquals("access-b", store.snapshot()?.accessToken)
    }

    @Test
    fun lateRefreshCantUndoALogout() = runTest {
        store.startSession(session("a"))
        assertTrue(store.replace(expectedGeneration = 1, tokens = null))

        assertFalse(store.replace(expectedGeneration = 1, tokens("late", generation = 1)))
        assertNull(store.snapshot())
    }

    @Test
    fun generationIsNotReusedAfterALogoutAndRestart() = runTest {
        store.startSession(session("a"))
        store.replace(expectedGeneration = 1, tokens = null)

        val restarted = SessionStore(storage)
        restarted.startSession(session("b"))

        assertEquals(2, restarted.snapshot()?.generation)
    }

    @Test
    fun damagedDataMeansSignedOut() = runTest {
        storage.values["session"] = "not json"

        assertNull(store.snapshot())
    }

    @Test
    fun failedReadIsNotSignedOut() = runTest {
        store.startSession(session("a"))
        val restarted = SessionStore(storage)

        storage.readError = IllegalStateException("locked")
        assertFailsWith<IllegalStateException> { restarted.snapshot() }
        assertNull(restarted.record.value)

        storage.readError = null
        assertEquals("access-a", restarted.snapshot()?.accessToken)
    }

    @Test
    fun newTokensAreUsableWhenSavingFails() = runTest {
        store.startSession(session("a"))
        storage.writeError = IllegalStateException("disk full")

        assertFailsWith<IllegalStateException> { store.replace(1, tokens("new", generation = 1)) }

        assertEquals("access-new", store.snapshot()?.accessToken)
    }

    @Test
    fun cancellingDoesNotStopASave() = runTest {
        store.load()
        val login = launch(start = CoroutineStart.UNDISPATCHED) { store.startSession(session("a")) }

        login.cancel()
        login.join()

        assertEquals("access-a", SessionStore(storage).snapshot()?.accessToken)
    }

    @Test
    fun toStringHidesTheTokens() {
        assertFalse("access-a" in session("a").toString())
        assertFalse("access-a" in SessionRecord(1, session("a")).toString())
    }
}