package com.group6.roommate.core.auth

import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import okhttp3.Authenticator
import okhttp3.HttpUrl
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route

internal class TokenAuthenticator(
    private val tokens: TokenStore,
    private val apiUrl: HttpUrl,
    private val refreshApi: RefreshApi,
) : Authenticator {
    private val refreshLock = Any()
    private var pendingRotation: Rotation? = null

    override fun authenticate(route: Route?, response: Response): Request? {
        val request = response.request
        val attempt = request.tag(AuthAttempt::class.java) ?: return null
        if (attempt.retried || !request.url.sameOriginAs(apiUrl)) return null
        if (request.header("Authorization") == null || request.body?.isOneShot() == true) return null

        // Wait for the current rotation and reuse its result for simultaneous 401 responses.
        val accessToken = synchronized(refreshLock) {
            runBlocking {
                val current = tokens.current() ?: return@runBlocking null
                if (current.id != attempt.sessionId) return@runBlocking null
                if (current.revision != attempt.revision) return@runBlocking current.accessToken

                // If storage fails, keep the server result so a later call can retry the write.
                val rotation = pendingRotation?.takeIf { it.attempt == attempt }
                    ?: Rotation(attempt, refresh(current.refreshToken)).also { pendingRotation = it }
                val updated = rotation.tokens
                val retryToken = if (updated == null) {
                    tokens.expire(current)
                    null
                } else {
                    updated.accessToken.takeIf { tokens.rotate(current, updated) }
                }
                pendingRotation = null
                retryToken
            }
        } ?: return null

        return request.newBuilder()
            .header("Authorization", "Bearer $accessToken")
            .tag(AuthAttempt::class.java, attempt.copy(retried = true))
            .build()
    }

    private data class Rotation(val attempt: AuthAttempt, val tokens: RefreshResponse?)

    private fun refresh(refreshToken: String): RefreshResponse? = try {
        val response = refreshApi.refresh(RefreshRequest(refreshToken)).execute()
        response.errorBody()?.close()
        response.body()?.takeIf { it.accessToken.isNotBlank() && it.refreshToken.isNotBlank() }
    } catch (_: IOException) {
        null
    } catch (_: SerializationException) {
        null
    }
}
