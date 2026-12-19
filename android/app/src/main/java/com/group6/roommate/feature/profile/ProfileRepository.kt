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
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST

private interface ProfileApi {
    @GET("me")
    suspend fun me(): Response<Profile>

    /** Public: it ends the session named by the refresh token, so it works with an expired access token. */
    @SkipSession
    @POST("auth/logout")
    suspend fun logout(@Body body: LogoutInput): Response<Unit>
}

@Serializable
private data class LogoutInput(val refreshToken: String)

@Serializable
internal data class Profile(
    val id: String,
    val email: String,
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
