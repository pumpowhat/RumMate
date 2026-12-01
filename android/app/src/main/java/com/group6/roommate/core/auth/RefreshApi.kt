package com.group6.roommate.core.auth

import kotlinx.serialization.Serializable
import retrofit2.Call
import retrofit2.http.Body
import retrofit2.http.POST

internal interface RefreshApi {
    @POST("auth/refresh")
    fun refresh(@Body body: RefreshRequest): Call<RefreshResponse>
}

@Serializable
internal data class RefreshRequest(val refreshToken: String)

@Serializable
internal data class RefreshResponse(val accessToken: String, val refreshToken: String)
