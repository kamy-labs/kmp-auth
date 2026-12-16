package com.tk.auth.internal

import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest

class DeviceIdentityTest {
    private val storage = FakeSecureStorage()

    @Test
    fun valuesSurviveARestart() = runTest {
        val first = DeviceIdentity(storage)
        val restarted = DeviceIdentity(storage)

        assertEquals(first.deviceId(), restarted.deviceId())
        assertEquals(first.guestSecret(), restarted.guestSecret())
    }

    @Test
    fun everyInstallationGetsItsOwnValues() = runTest {
        val one = DeviceIdentity(storage)
        val other = DeviceIdentity(FakeSecureStorage())

        assertNotEquals(one.deviceId(), other.deviceId())
        assertNotEquals(one.guestSecret(), other.guestSecret())
    }

    @Test
    fun guestSecretIs32BytesInUrlSafeBase64() = runTest {
        val secret = DeviceIdentity(storage).guestSecret()

        assertFalse('=' in secret)
        assertEquals(32, Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).decode(secret).size)
    }

    @Test
    fun parallelFirstUseCreatesOneValue() = runTest {
        val identity = DeviceIdentity(storage)

        val ids = List(10) { async { identity.deviceId() } }.awaitAll()

        assertEquals(1, ids.toSet().size)
    }
}