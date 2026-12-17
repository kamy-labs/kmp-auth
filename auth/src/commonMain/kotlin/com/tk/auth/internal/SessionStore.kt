package com.tk.auth.internal

import com.tk.auth.Account
import com.tk.network.TokenSnapshot
import com.tk.network.TokenStore
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The tokens and their account. Not a data class, so that toString() can't print the tokens. */
@Serializable
internal class Session(
    val accessToken: String,
    val refreshToken: String,
    val expiresAtEpochMs: Long,
    val account: Account,
)

/** Saved as one value, so the session and its generation can't get out of step. */
@Serializable
internal class SessionRecord(
    /** Goes up with every new session and is kept after a logout, so a number is never used twice. */
    val generation: Long = 0,
    /** Null when signed out. */
    val session: Session? = null,
)

/** Keeps the current session in memory and in [storage]. */
internal class SessionStore(private val storage: SecureStorage) : TokenStore {
    private val mutex = Mutex()
    private val _record = MutableStateFlow<SessionRecord?>(null)

    /** Null until the saved session has been read. */
    val record: StateFlow<SessionRecord?> = _record.asStateFlow()

    /** Reads the saved session, if that hasn't been done yet. */
    suspend fun load(): SessionRecord = mutex.withLock { current() }

    override suspend fun snapshot(): TokenSnapshot? {
        val record = load()
        return record.session?.let {
            TokenSnapshot(it.accessToken, it.refreshToken, it.expiresAtEpochMs, record.generation)
        }
    }

    override suspend fun replace(expectedGeneration: Long, tokens: TokenSnapshot?): Boolean = mutex.withLock {
        val record = current()
        val session = record.session
        if (session == null || record.generation != expectedGeneration) return false
        val newSession = tokens?.let {
            Session(it.accessToken, it.refreshToken, it.expiresAtEpochMs, session.account)
        }
        save(SessionRecord(record.generation, newSession))
        true
    }

    /** After a login or link. Replaces the current session, if there is one. */
    suspend fun startSession(session: Session): Unit = mutex.withLock {
        save(SessionRecord(current().generation + 1, session))
    }

    /** After a logout or account deletion. The generation goes up, so a late refresh can't bring the session back. */
    suspend fun endSession(): Unit = mutex.withLock {
        save(SessionRecord(current().generation + 1, null))
    }

    private suspend fun current(): SessionRecord =
        _record.value ?: parse(storage.read(KEY)).also { _record.value = it }

    /**
     * Updates the memory first: if saving fails, the app can still use the new tokens until it is closed.
     * The old ones no longer work on the server.
     */
    private suspend fun save(record: SessionRecord) = withContext(NonCancellable) {
        _record.value = record
        storage.write(KEY, json.encodeToString(record))
    }

    private fun parse(text: String?): SessionRecord = try {
        text?.let { json.decodeFromString<SessionRecord>(it) } ?: SessionRecord()
    } catch (_: IllegalArgumentException) { // damaged: start signed out
        SessionRecord()
    }

    private companion object {
        const val KEY = "session"
        val json = Json { ignoreUnknownKeys = true }
    }
}