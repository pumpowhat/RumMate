package com.group6.roommate.core.network

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.jsonPrimitive

sealed interface ApiResult<out T> {
    data class Success<T>(val value: T) : ApiResult<T>
    data class HttpError(val statusCode: Int, val error: ApiError?) : ApiResult<Nothing>
    data class NetworkError(val cause: Exception) : ApiResult<Nothing>
}

@Serializable
data class ApiError(
    val statusCode: Int,
    val error: String,
    /** Always a string in our API (`docs/api-conventions.md`); NestJS's default array is joined by newlines. */
    @Serializable(with = ErrorMessageSerializer::class) val message: String,
    val details: JsonElement? = null,
)

internal object ErrorMessageSerializer : JsonTransformingSerializer<String>(String.serializer()) {
    override fun transformDeserialize(element: JsonElement): JsonElement =
        if (element is JsonArray) JsonPrimitive(element.joinToString("\n") { it.jsonPrimitive.content }) else element
}
