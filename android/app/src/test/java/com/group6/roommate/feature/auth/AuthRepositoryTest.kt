package com.group6.roommate.feature.auth

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.di.createApiRetrofit
import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AuthRepositoryTest {
    @get:Rule val server = MockWebServer()
    @get:Rule val folder = TemporaryFolder()

    private val storageScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val json = Json { ignoreUnknownKeys = true }
    private val tokens by lazy {
        TokenStore(PreferenceDataStoreFactory.create(scope = storageScope) {
            folder.root.resolve("auth-test.preferences_pb")
        })
    }
    private val auth by lazy {
        AuthRepository(createApiRetrofit(server.url("/api/v1/"), tokens, json), ApiCall(json), tokens)
    }

    @After
    fun stopStorage() = storageScope.cancel()

    @Test
    fun successfulLoginRegistrationAndGooglePersistTheSession() = runBlocking<Unit> {
        respond(200, """{"accessToken":"login-access","refreshToken":"login-refresh"}""")
        assertEquals(ApiResult.Success(SignIn.Done), auth.login(" user@example.com ", "mật khẩu 123"))
        assertRequest("login", """{"email":"user@example.com","password":"mật khẩu 123"}""")
        assertEquals("login-access", tokens.current()?.accessToken)
        assertEquals("login-refresh", tokens.current()?.refreshToken)

        respond(201, """{"accessToken":"register-access","refreshToken":"register-refresh"}""")
        assertEquals(ApiResult.Success(SignIn.Done), auth.register("user@example.com", "password1", " Minh "))
        assertRequest("register", """{"email":"user@example.com","password":"password1","displayName":"Minh"}""")
        assertEquals("register-access", tokens.current()?.accessToken)
        assertEquals("register-refresh", tokens.current()?.refreshToken)

        respond(200, """{"accessToken":"google-access","refreshToken":"google-refresh"}""")
        assertEquals(ApiResult.Success(SignIn.Done), auth.google("fake-id-token"))
        assertRequest("google", """{"idToken":"fake-id-token"}""")
        assertTrue(tokens.isSignedIn.first())
        assertEquals("google-access", tokens.current()?.accessToken)
        assertEquals("google-refresh", tokens.current()?.refreshToken)
    }

    @Test
    fun anUnverifiedAccountMustEnterItsCodeBeforeItIsSignedIn() = runBlocking<Unit> {
        respond(202, """{"emailVerificationRequired":true,"codeSent":true}""")
        assertEquals(ApiResult.Success(SignIn.CodeSent), auth.register("user@example.com", "password1", "Minh"))
        server.takeRequest(1, TimeUnit.SECONDS)
        respond(202, """{"emailVerificationRequired":true,"codeSent":false}""")
        assertEquals(ApiResult.Success(SignIn.CodePending), auth.login("user@example.com", "password1"))
        server.takeRequest(1, TimeUnit.SECONDS)
        assertFalse(tokens.isSignedIn.first())

        server.enqueue(MockResponse().setResponseCode(204))
        assertTrue(auth.verifyEmail(" user@example.com ", "ABCDEFGH") is ApiResult.Success)
        assertRequest("verify-email", """{"email":"user@example.com","code":"ABCDEFGH"}""")
        assertFalse(tokens.isSignedIn.first())
    }

    @Test
    fun aForgottenPasswordIsResetWithTheEmailedCode() = runBlocking<Unit> {
        server.enqueue(MockResponse().setResponseCode(204))
        assertTrue(auth.forgotPassword(" user@example.com ") is ApiResult.Success)
        assertRequest("forgot-password", """{"email":"user@example.com"}""")

        server.enqueue(MockResponse().setResponseCode(204))
        assertTrue(auth.resetPassword("user@example.com", "ABCDEFGH", "password1") is ApiResult.Success)
        assertRequest("reset-password", """{"email":"user@example.com","code":"ABCDEFGH","password":"password1"}""")
        assertFalse(tokens.isSignedIn.first())
    }

    @Test
    fun rejectedLoginDoesNotRefreshOrReplaceTheExistingSession() = runBlocking<Unit> {
        tokens.save("old-access", "old-refresh")
        errorResponse(401)
        assertEquals(401, (auth.login("user@example.com", "incorrect") as ApiResult.HttpError).statusCode)
        assertRequest("login", """{"email":"user@example.com","password":"incorrect"}""")
        assertEquals(1, server.requestCount)
        assertEquals("old-refresh", tokens.current()?.refreshToken)
    }

    @Test
    fun failuresPreserveStatusAndValidationDetailsWithoutSigningIn() = runBlocking<Unit> {
        errorResponse(403)
        errorResponse(409)
        errorResponse(503)
        val details = """[{"field":"displayName","message":"invalid"}]"""
        respond(400, """{"statusCode":400,"error":"Bad Request","message":"Invalid","details":$details}""")
        respond(200, """{"accessToken":"","refreshToken":"refresh"}""")

        assertEquals(403, (auth.login("user@example.com", "password1") as ApiResult.HttpError).statusCode)
        assertEquals(409, (auth.register("user@example.com", "password1", "Minh") as ApiResult.HttpError).statusCode)
        assertEquals(503, (auth.google("fake-id-token") as ApiResult.HttpError).statusCode)
        val invalid = auth.register("user@example.com", "password1", "Minh") as ApiResult.HttpError
        assertEquals(400, invalid.statusCode)
        assertEquals(json.parseToJsonElement(details), invalid.error?.details)
        assertTrue(auth.login("user@example.com", "password1") is ApiResult.NetworkError)
        assertFalse(tokens.isSignedIn.first())
    }

    private fun errorResponse(status: Int) = respond(status, """{"statusCode":$status,"error":"Error","message":"Rejected"}""")

    private fun respond(status: Int, body: String) {
        server.enqueue(MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body))
    }

    private fun assertRequest(path: String, body: String) {
        val request = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        assertEquals("POST", request.method)
        assertEquals("/api/v1/auth/$path", request.path)
        assertEquals(json.parseToJsonElement(body), json.parseToJsonElement(request.body.readUtf8()))
        assertNull(request.getHeader("Authorization"))
    }
}
