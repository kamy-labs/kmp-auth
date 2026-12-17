package com.tk.auth.internal

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Call once per name: DataStore allows only one instance per file. */
internal fun androidSecureStorage(context: Context, name: String): SecureStorage {
    val fullName = "com.tk.auth.$name"
    return AndroidSecureStorage(
        dataStore = PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }, // damaged file: start empty
            produceFile = { context.preferencesDataStoreFile(fullName) },
        ),
        cipher = AesGcmCipher { keystoreKey(fullName) },
    )
}

/** Keeps each value encrypted in DataStore. */
internal class AndroidSecureStorage(
    private val dataStore: DataStore<Preferences>,
    private val cipher: AesGcmCipher,
) : SecureStorage {
    /** Throws if the file can't be read; null if the value can't be decrypted, for example after a restore. */
    override suspend fun read(key: String): String? = withContext(Dispatchers.IO) {
        dataStore.data.first()[stringPreferencesKey(key)]?.let { cipher.decrypt(it, key) }
    }

    override suspend fun write(key: String, value: String?) {
        withContext(Dispatchers.IO) {
            val encrypted = value?.let { cipher.encrypt(it, key) }
            dataStore.edit { values ->
                if (encrypted == null) values.remove(stringPreferencesKey(key)) else values[stringPreferencesKey(key)] = encrypted
            }
        }
    }
}