package com.tk.auth

import com.tk.auth.internal.FakeSecureStorage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

class AuthModuleTest {
    private val storageNames = mutableListOf<String>()
    private val context = PlatformContext { name ->
        storageNames += name
        FakeSecureStorage()
    }

    private fun config(url: String) = authConfig {
        baseUrl = url
        clientInfo = ClientInfo("android", "1.0.0")
    }

    @Test
    fun sameBaseUrlGivesSameManager() {
        val first = AuthModule.create(config("https://same.example.com"), context)
        val second = AuthModule.create(config("https://same.example.com/"), context)

        assertSame(first, second)
        assertEquals(listOf("https_same_example_com"), storageNames)
    }

    @Test
    fun otherBaseUrlGivesOtherManagerAndStorage() {
        val first = AuthModule.create(config("https://one.example.com"), context)
        val second = AuthModule.create(config("https://two.example.com"), context)

        assertNotSame(first, second)
        assertEquals(listOf("https_one_example_com", "https_two_example_com"), storageNames)
    }

    @Test
    fun createdOnceWhenCalledFromManyThreads() = runTest {
        val managers = withContext(Dispatchers.Default) {
            List(20) { async { AuthModule.create(config("https://threads.example.com"), context) } }.awaitAll()
        }

        assertEquals(1, managers.toSet().size)
        assertEquals(1, storageNames.size)
    }

    @Test
    fun storageNameKeepsOnlyLettersAndDigits() {
        assertEquals("https_api_example_com_v1", storageName(" https://API.example.com/v1/ "))
    }
}