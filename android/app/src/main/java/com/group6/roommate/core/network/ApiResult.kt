package com.group6.roommate.core.network

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

sealed interface ApiResult<out T> {
    data class Success<T>(val value: T) : ApiResult<T>
    data class HttpError(val statusCode: Int, val error: ApiError?) : ApiResult<Nothing>
    data class NetworkError(val cause: Exception) : ApiResult<Nothing>
}

@Serializable
data class ApiError(
    val statusCode: Int,
    val error: String,
    val message: String,
    val details: JsonElement? = null,
)
