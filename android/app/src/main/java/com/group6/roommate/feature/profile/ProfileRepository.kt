package com.group6.roommate.feature.profile

import com.group6.roommate.core.auth.SkipSession
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.notification.DeviceRegistration
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Multipart
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Part

private interface ProfileApi {
    @GET("me")
    suspend fun me(): Response<Profile>

    @PATCH("me")
    suspend fun updateMe(@Body body: UpdateProfileInput): Response<Profile>

    @POST("me/email-verification")
    suspend fun sendVerification(): Response<Unit>

    @SkipSession
    @POST("auth/verify-email")
    suspend fun verifyEmail(@Body body: VerifyEmailInput): Response<Unit>

    @Multipart
    @POST("files")
    suspend fun uploadAvatar(@Part file: MultipartBody.Part): Response<UploadedAvatarFile>

    /** Public: it ends the session named by the refresh token, so it works with an expired access token. */
    @SkipSession
    @POST("auth/logout")
    suspend fun logout(@Body body: LogoutInput): Response<Unit>
}

@Serializable
private data class LogoutInput(val refreshToken: String)

@Serializable
private data class VerifyEmailInput(val email: String, val code: String)

@Serializable
internal data class UpdateProfileInput(
    val displayName: String? = null,
    val avatarFileId: String? = null,
)

@Serializable
internal data class UploadedAvatarFile(
    val id: String,
    val mimeType: String,
    val sizeBytes: Long,
)

@Serializable
internal data class Profile(
    val id: String,
    val email: String,
    /** Older servers do not say; then the app does not ask for a code. */
    val emailVerified: Boolean = true,
    val displayName: String,
    val avatarUrl: String? = null,
    val systemRole: String = "USER",
) {
    val isAdmin get() = systemRole == "ADMIN"
}

/**
 * The signed-in user's profile, kept for the whole app so every top bar shows the same avatar
 * without asking the server again. The copy belongs to one session: after a new sign-in it is
 * fetched again.
 */
@Singleton
internal class ProfileRepository @Inject constructor(
    retrofit: Retrofit,
    private val apiCall: ApiCall,
    private val tokens: TokenStore,
    private val devices: DeviceRegistration,
) {
    private val api = retrofit.create(ProfileApi::class.java)
    private var sessionId: String? = null
    private val _profile = MutableStateFlow<Profile?>(null)
    val profile: StateFlow<Profile?> = _profile.asStateFlow()

    /** Fetches `GET /me` unless this session already has it, or always with [force]. */
    suspend fun load(force: Boolean = false): ApiResult<Profile?> {
        val session = tokens.current()?.id
        if (session != sessionId) {
            sessionId = session
            _profile.value = null
        }
        _profile.value?.let { if (!force) return ApiResult.Success(it) }
        val result = apiCall { api.me() }
        if (result is ApiResult.Success && session == tokens.current()?.id) _profile.value = result.value
        return result
    }

    /** Uploads a personal avatar image via `POST /files` (multipart field `file`, without `roomId`). */
    suspend fun uploadAvatar(
        bytes: ByteArray,
        fileName: String,
        mimeType: String,
    ): ApiResult<UploadedAvatarFile?> {
        val mediaType = mimeType.toMediaTypeOrNull() ?: "application/octet-stream".toMediaType()
        val part = MultipartBody.Part.createFormData("file", fileName, bytes.toRequestBody(mediaType))
        return apiCall { api.uploadAvatar(part) }
    }

    /** Updates display name and/or avatar file via `PATCH /me`, then refreshes `GET /me`. */
    suspend fun updateProfile(
        displayName: String? = null,
        avatarFileId: String? = null,
    ): ApiResult<Profile?> {
        val session = tokens.current()?.id
        val result = apiCall { api.updateMe(UpdateProfileInput(displayName, avatarFileId)) }
        if (result is ApiResult.Success && session == tokens.current()?.id) {
            _profile.value = result.value
            load(force = true)
        }
        return result
    }

    /** Emails a new code to the signed-in user. */
    suspend fun sendVerification(): ApiResult<Unit?> = apiCall { api.sendVerification() }

    /** Uses the code from the email, then refreshes `GET /me`. */
    suspend fun verifyEmail(code: String): ApiResult<Unit?> {
        val email = _profile.value?.email ?: return ApiResult.NetworkError(IOException("Profile is not loaded"))
        val result = apiCall { api.verifyEmail(VerifyEmailInput(email, code)) }
        if (result is ApiResult.Success) load(force = true)
        return result
    }

    /**
     * Ends the session on the server, then signs out on this phone. The local sign-out happens
     * even when the server cannot be reached, so the user is never stuck signed in.
     */
    suspend fun logout() {
        // While still signed in, so this phone stops getting the user's pushes.
        devices.unregister()
        tokens.current()?.let { session ->
            apiCall { api.logout(LogoutInput(session.refreshToken)) }
        }
        sessionId = null
        _profile.value = null
        try {
            tokens.clear()
        } catch (_: IOException) {
            // The DataStore file could not be written; the next request still fails with 401.
        }
    }
}
