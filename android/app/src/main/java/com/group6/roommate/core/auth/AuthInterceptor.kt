package com.group6.roommate.core.auth

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response

internal class AuthInterceptor(
    private val tokens: TokenStore,
    private val apiUrl: HttpUrl,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!request.url.sameOriginAs(apiUrl)) return chain.proceed(request)
        val session = runBlocking { tokens.current() } ?: return chain.proceed(request)
        return chain.proceed(
            request.newBuilder()
                .header("Authorization", "Bearer ${session.accessToken}")
                .tag(AuthAttempt::class.java, AuthAttempt(session.id, session.revision))
                .build(),
        )
    }
}

internal data class AuthAttempt(val sessionId: String, val revision: Long, val retried: Boolean = false)

internal fun HttpUrl.sameOriginAs(other: HttpUrl): Boolean =
    scheme == other.scheme && host == other.host && port == other.port
