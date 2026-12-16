package com.tk.auth.internal

import com.tk.auth.AuthError
import com.tk.auth.AuthResult
import com.tk.network.ApiError
import com.tk.network.ApiResult
import kotlin.test.Test
import kotlin.test.assertEquals

class AuthResultMappingTest {
    @Test
    fun successKeepsTheData() {
        val result = ApiResult.Success("data", status = 200).toAuthResult()

        assertEquals(AuthResult.Success("data"), result)
    }

    @Test
    fun failureKeepsTheServerError() {
        val error = ApiError.Http(status = 400, code = "AUTH_VALIDATION_FAILED", message = "Request is invalid")

        val result = ApiResult.Failure(error).toAuthResult()

        assertEquals(AuthResult.Failure(AuthError.Api(error)), result)
    }
}