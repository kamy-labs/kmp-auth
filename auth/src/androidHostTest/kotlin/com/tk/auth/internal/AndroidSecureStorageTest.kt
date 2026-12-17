package com.tk.auth.internal

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import java.nio.file.Files
import javax.crypto.KeyGenerator
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class AndroidSecureStorageTest {
    private val folder: File = Files.createTempDirectory("auth").toFile()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dataStore = PreferenceDataStoreFactory.create(scope = scope) { File(folder, "test.preferences_pb") }
    private val storage = AndroidSecureStorage(dataStore, AesGcmCipher { key })

    @AfterTest
    fun tearDown() {
        scope.cancel()
        folder.deleteRecursively()
    }

    @Test
    fun readsWhatWasWritten() = runBlocking {
        storage.write("session", "secret-token")

        assertEquals("secret-token", storage.read("session"))
        assertNull(storage.read("device_id"))
    }

    @Test
    fun savesOnlyEncryptedText() = runBlocking {
        storage.write("session", "secret-token")

        val saved = dataStore.data.first()[stringPreferencesKey("session")]!!
        assertFalse("secret-token" in saved)
    }

    @Test
    fun writingNullRemovesTheValue() = runBlocking {
        storage.write("session", "secret-token")
        storage.write("session", null)

        assertNull(storage.read("session"))
    }

    @Test
    fun valueFromAnotherKeyReadsAsNull() = runBlocking { // like a backup restored on another phone
        storage.write("session", "secret-token")
        val otherKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        assertNull(AndroidSecureStorage(dataStore, AesGcmCipher { otherKey }).read("session"))
    }

    @Test
    fun valueFromAnotherKeyStartsSignedOut() = runBlocking {
        SessionStore(storage).startSession(Session("access", "refresh", 0, com.tk.auth.Account("a1")))
        val otherKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        val record = SessionStore(AndroidSecureStorage(dataStore, AesGcmCipher { otherKey })).load()
        assertNull(record.session)
    }
}