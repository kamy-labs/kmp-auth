package com.tk.auth

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AuthConfigTest {
    @Test
    fun clientInfoIsRequired() {
        val error = assertFailsWith<IllegalArgumentException> {
            authConfig { baseUrl = "https://api.example.com" }
        }

        assertEquals("authConfig: clientInfo is required", error.message)
    }

    @Test
    fun deviceIdHeaderCanBeLeftOut() {
        val config = authConfig {
            baseUrl = "https://api.example.com"
            clientInfo = ClientInfo("android", "1.0.0")
            deviceIdHeaderName = null
        }

        assertEquals(null, config.deviceIdHeaderName)
    }
}