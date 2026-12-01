package com.group6.roommate.core.auth

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.group6.roommate.core.di.createApiRetrofit
import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import retrofit2.Response
import retrofit2.http.GET

class TokenAuthenticatorTest {
    @get:Rule val server = MockWebServer()
    @get:Rule val folder = TemporaryFolder()

    private val storageScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val json = Json { ignoreUnknownKeys = true }
    private val failNextWrite = AtomicBoolean(false)
    private val tokens by lazy {
        val storage = PreferenceDataStoreFactory.create(scope = storageScope) {
            folder.root.resolve("session.preferences_pb")
        }
        TokenStore(object : DataStore<Preferences> by storage {
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
                if (failNextWrite.getAndSet(false)) throw IOException("Test storage failure")
                return storage.updateData(transform)
            }
        })
    }
    private val api by lazy { createApiRetrofit(server.url("/api/v1/"), tokens, json).create(ProfileApi::class.java) }

    @After
    fun stopStorage() = storageScope.cancel()

    @Test
    fun refreshesOnceAndRetriesWithTheSavedTokens() = runBlocking {
        tokens.save("old-access", "old-refresh")
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(rotatedTokens())
        server.enqueue(profile())

        assertEquals(Profile("Nhật"), api.me().body())
        val firstRequest = nextRequest()
        assertEquals("/api/v1/me", firstRequest.path)
        assertEquals("Bearer old-access", firstRequest.getHeader("Authorization"))
        val refresh = nextRequest()
        assertEquals("POST", refresh.method)
        assertEquals("/api/v1/auth/refresh", refresh.path)
        assertNull(refresh.getHeader("Authorization"))
        assertEquals(RefreshRequest("old-refresh"), json.decodeFromString<RefreshRequest>(refresh.body.readUtf8()))
        val retry = nextRequest()
        assertEquals("/api/v1/me", retry.path)
        assertEquals("Bearer new-access", retry.getHeader("Authorization"))
        assertEquals("new-access", tokens.current()?.accessToken)
        assertEquals("new-refresh", tokens.current()?.refreshToken)
        assertEquals(3, server.requestCount)
    }

    @Test
    fun rejectedRefreshClearsTokensAndEmitsLogoutWithoutReposting() = runBlocking {
        tokens.save("old-access", "old-refresh")
        val logout = async(start = CoroutineStart.UNDISPATCHED) { tokens.logoutEvents.first() }
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(rotatedTokens())

        assertEquals(401, api.me().code())
        withTimeout(5_000) { logout.await() }
        assertFalse(tokens.isSignedIn.first())
        assertNull(tokens.current())
        assertEquals(2, server.requestCount)
    }

    @Test
    fun serverErrorDuringRefreshKeepsTheSessionForALaterRetry() = runBlocking {
        tokens.save("old-access", "old-refresh")
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(rotatedTokens())
        server.enqueue(profile())

        assertEquals(401, api.me().code())
        assertTrue(tokens.isSignedIn.first())
        assertEquals("old-refresh", tokens.current()?.refreshToken)
        assertEquals(Profile("Nhật"), api.me().body())
        assertEquals("new-refresh", tokens.current()?.refreshToken)
        assertEquals(5, server.requestCount)
    }

    @Test
    fun networkFailureDuringRefreshKeepsTheSession() = runBlocking {
        tokens.save("old-access", "old-refresh")
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))

        assertEquals(401, api.me().code())
        assertTrue(tokens.isSignedIn.first())
        assertEquals("old-access", tokens.current()?.accessToken)
    }

    @Test
    fun repeatedUnauthorizedStopsAfterOneRetry() = runBlocking {
        tokens.save("old-access", "old-refresh")
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(rotatedTokens())
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(rotatedTokens())

        assertEquals(401, api.me().code())
        assertEquals(3, server.requestCount)
        assertEquals("new-refresh", tokens.current()?.refreshToken)
    }

    @Test
    fun concurrentUnauthorizedRequestsReuseOneRotation() = runBlocking {
        tokens.save("old-access", "old-refresh")
        val initialRequests = CountDownLatch(2)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v1/auth/refresh" -> rotatedTokens()
                request.getHeader("Authorization") == "Bearer old-access" -> {
                    initialRequests.countDown()
                    if (initialRequests.await(5, TimeUnit.SECONDS)) MockResponse().setResponseCode(401)
                    else MockResponse().setResponseCode(500)
                }
                request.getHeader("Authorization") == "Bearer new-access" -> profile()
                else -> MockResponse().setResponseCode(400)
            }
        }

        val first = async { api.me() }
        val second = async { api.me() }
        assertTrue(first.await().isSuccessful)
        assertTrue(second.await().isSuccessful)
        assertEquals(5, server.requestCount)
    }

    @Test
    fun refreshInFlightCannotOverwriteOrUseAnotherLogin() = runBlocking {
        tokens.save("old-access", "old-refresh")
        val refreshStarted = CountDownLatch(1)
        val releaseRefresh = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/auth/refresh" -> {
                    refreshStarted.countDown()
                    if (releaseRefresh.await(5, TimeUnit.SECONDS)) rotatedTokens()
                    else MockResponse().setResponseCode(500)
                }
                else -> MockResponse().setResponseCode(401)
            }
        }

        val response = async(start = CoroutineStart.UNDISPATCHED) { api.me() }
        try {
            assertTrue(refreshStarted.await(5, TimeUnit.SECONDS))
            tokens.save("another-access", "another-refresh")
        } finally {
            releaseRefresh.countDown()
        }
        assertEquals(401, response.await().code())
        assertEquals("another-refresh", tokens.current()?.refreshToken)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun retriesFailedStorageWriteWithoutReusingTheRefreshToken() = runBlocking {
        tokens.save("old-access", "old-refresh")
        failNextWrite.set(true)
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(rotatedTokens())
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(profile())

        assertTrue(ApiCall(json).invoke { api.me() } is ApiResult.NetworkError)
        assertEquals(Profile("Nhật"), api.me().body())
        assertEquals("new-refresh", tokens.current()?.refreshToken)
        assertEquals(listOf("GET", "POST", "GET", "GET"), List(4) { nextRequest().method })
        assertEquals(4, server.requestCount)
    }

    @Test
    fun apiResultPreservesValidationDetailsAndUnstructuredHttpStatus() = runBlocking {
        val call = ApiCall(json)
        server.enqueue(MockResponse().setResponseCode(422).setBody(
            """{"statusCode":422,"error":"Unprocessable Entity","message":"Check the form","details":[{"field":"email","message":"Invalid"}]}""",
        ))
        server.enqueue(MockResponse().setResponseCode(502).setBody("Bad gateway"))

        val validation = call { api.me() } as ApiResult.HttpError
        val details = validation.error?.details?.jsonArray?.single()?.jsonObject
        assertEquals(422, validation.statusCode)
        assertEquals("email", details?.get("field")?.jsonPrimitive?.content)
        assertEquals(ApiResult.HttpError(502, null), call { api.me() })
    }

    @Test
    fun apiErrorJoinsAnArrayMessage() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(400).setBody(
            """{"statusCode":400,"error":"Bad Request","message":["email must be an email","name should not be empty"]}""",
        ))

        val error = (ApiCall(json).invoke { api.me() } as ApiResult.HttpError).error
        assertEquals("email must be an email\nname should not be empty", error?.message)
    }

    private fun nextRequest() = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))

    private fun rotatedTokens() =
        MockResponse().setBody("""{"accessToken":"new-access","refreshToken":"new-refresh"}""")

    private fun profile() =
        MockResponse().setBody("""{"displayName":"Nhật"}""")
}

private interface ProfileApi {
    @GET("me")
    suspend fun me(): Response<Profile>
}

@Serializable
private data class Profile(val displayName: String)
