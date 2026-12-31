package com.group6.roommate.feature.auth

import com.group6.roommate.core.auth.RefreshResponse
import com.group6.roommate.core.auth.SkipSession
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import java.io.IOException
import javax.inject.Inject
import kotlinx.serialization.Serializable
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.Body
import retrofit2.http.POST

private interface AuthApi {
    @SkipSession
    @POST("auth/login")
    suspend fun login(@Body input: LoginInput): Response<RefreshResponse>

    @SkipSession
    @POST("auth/register")
    suspend fun register(@Body input: RegisterInput): Response<RefreshResponse>

    @SkipSession
    @POST("auth/google")
    suspend fun google(@Body input: GoogleInput): Response<RefreshResponse>

    @SkipSession
    @POST("auth/forgot-password")
    suspend fun forgotPassword(@Body input: ForgotPasswordInput): Response<Unit>

    @SkipSession
    @POST("auth/reset-password")
    suspend fun resetPassword(@Body input: ResetPasswordInput): Response<Unit>
}

@Serializable
private data class LoginInput(val email: String, val password: String)

@Serializable
private data class RegisterInput(val email: String, val password: String, val displayName: String)

@Serializable
private data class GoogleInput(val idToken: String)

@Serializable
private data class ForgotPasswordInput(val email: String)

@Serializable
private data class ResetPasswordInput(val email: String, val code: String, val password: String)

internal class AuthRepository @Inject constructor(
    retrofit: Retrofit,
    private val apiCall: ApiCall,
    private val tokens: TokenStore,
) {
    private val api = retrofit.create(AuthApi::class.java)

    suspend fun login(email: String, password: String): ApiResult<Unit> =
        saveSession { api.login(LoginInput(email.trim(), password)) }

    suspend fun register(email: String, password: String, displayName: String): ApiResult<Unit> =
        saveSession { api.register(RegisterInput(email.trim(), password, displayName.trim())) }

    suspend fun google(idToken: String): ApiResult<Unit> = saveSession { api.google(GoogleInput(idToken)) }

    /** Succeeds whether or not the email has an account, so nobody can find out who uses the app. */
    suspend fun forgotPassword(email: String): ApiResult<Unit?> =
        apiCall { api.forgotPassword(ForgotPasswordInput(email.trim())) }

    /** Signs out every device; the caller signs in again with the new password. */
    suspend fun resetPassword(email: String, code: String, password: String): ApiResult<Unit?> =
        apiCall { api.resetPassword(ResetPasswordInput(email.trim(), code, password)) }

    private suspend fun saveSession(call: suspend () -> Response<RefreshResponse>): ApiResult<Unit> =
        when (val result = apiCall(call)) {
            is ApiResult.Success -> {
                val session = result.value
                if (session == null || session.accessToken.isBlank() || session.refreshToken.isBlank()) {
                    ApiResult.NetworkError(IOException("Missing session tokens"))
                } else {
                    try {
                        tokens.save(session.accessToken, session.refreshToken)
                        ApiResult.Success(Unit)
                    } catch (error: IOException) {
                        ApiResult.NetworkError(error)
                    }
                }
            }
            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        }
}
