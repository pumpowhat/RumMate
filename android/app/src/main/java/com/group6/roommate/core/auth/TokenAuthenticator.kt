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
                val retryToken = when (val outcome = rotation.outcome) {
                    is RefreshOutcome.Rotated ->
                        outcome.tokens.accessToken.takeIf { tokens.rotate(current, outcome.tokens) }
                    // The server refused the refresh token (expired, revoked or reused): sign out.
                    RefreshOutcome.Rejected -> {
                        tokens.expire(current)
                        null
                    }
                    // Network failure or server error: keep the session so a later call can retry.
                    RefreshOutcome.Unavailable -> null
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

    private data class Rotation(val attempt: AuthAttempt, val outcome: RefreshOutcome)

    private sealed interface RefreshOutcome {
        data class Rotated(val tokens: RefreshResponse) : RefreshOutcome
        data object Rejected : RefreshOutcome
        data object Unavailable : RefreshOutcome
    }

    private fun refresh(refreshToken: String): RefreshOutcome = try {
        val response = refreshApi.refresh(RefreshRequest(refreshToken)).execute()
        response.errorBody()?.close()
        val body = response.body()?.takeIf { it.accessToken.isNotBlank() && it.refreshToken.isNotBlank() }
        when {
            body != null -> RefreshOutcome.Rotated(body)
            response.code() in REJECTED_REFRESH_CODES -> RefreshOutcome.Rejected
            else -> RefreshOutcome.Unavailable
        }
    } catch (_: IOException) {
        RefreshOutcome.Unavailable
    } catch (_: SerializationException) {
        RefreshOutcome.Unavailable
    }

    private companion object {
        /** Responses that mean the refresh token itself is no longer valid. */
        val REJECTED_REFRESH_CODES = setOf(400, 401, 403)
    }
}
