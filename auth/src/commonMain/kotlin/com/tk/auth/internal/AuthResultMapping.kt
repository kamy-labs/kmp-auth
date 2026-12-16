package com.tk.auth.internal

import com.tk.auth.AuthError
import com.tk.auth.AuthResult
import com.tk.network.ApiResult

internal fun <T> ApiResult<T>.toAuthResult(): AuthResult<T> = when (this) {
    is ApiResult.Success -> AuthResult.Success(data)
    is ApiResult.Failure -> AuthResult.Failure(AuthError.Api(error))
}