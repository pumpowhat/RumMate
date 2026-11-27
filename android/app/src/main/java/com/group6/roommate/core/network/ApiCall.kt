package com.group6.roommate.core.network

import java.io.IOException
import javax.inject.Inject
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import retrofit2.Response

class ApiCall @Inject constructor(private val json: Json) {
    suspend operator fun <T> invoke(call: suspend () -> Response<T>): ApiResult<T?> = try {
        val response = call()
        if (response.isSuccessful) {
            ApiResult.Success(response.body())
        } else {
            val error = try {
                response.errorBody()?.use { json.decodeFromString<ApiError>(it.string()) }
            } catch (_: SerializationException) {
                null
            }
            ApiResult.HttpError(response.code(), error)
        }
    } catch (error: IOException) {
        ApiResult.NetworkError(error)
    } catch (error: SerializationException) {
        ApiResult.NetworkError(error)
    }
}
