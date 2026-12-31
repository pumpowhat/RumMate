package com.group6.roommate.feature.profile

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.di.createApiRetrofit
import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.notification.DeviceRegistration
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
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProfileRepositoryTest {
    @get:Rule val server = MockWebServer()
    @get:Rule val folder = TemporaryFolder()

    private val storageScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val json = Json { ignoreUnknownKeys = true }
    private val tokens by lazy {
        TokenStore(PreferenceDataStoreFactory.create(scope = storageScope) {
            folder.root.resolve("profile-test.preferences_pb")
        })
    }
    private val noDevices = object : DeviceRegistration {
        override suspend fun unregister() = Unit
    }
    private val repository by lazy {
        ProfileRepository(createApiRetrofit(server.url("/api/v1/"), tokens, json), ApiCall(json), tokens, noDevices)
    }

    @After
    fun stopStorage() = storageScope.cancel()

    @Test
    fun loadReadsMeOnceAndKeepsItForTheSession() = runBlocking<Unit> {
        tokens.save("access", "refresh")
        respondMe("Minh")

        val first = repository.load()
        assertEquals("Minh", (first as ApiResult.Success).value?.displayName)
        val request = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        assertEquals("GET", request.method)
        assertEquals("/api/v1/me", request.path)
        assertEquals("Bearer access", request.getHeader("Authorization"))

        assertEquals("Minh", (repository.load() as ApiResult.Success).value?.displayName)
        assertEquals(1, server.requestCount)
        assertEquals("Minh", repository.profile.value?.displayName)
    }

    @Test
    fun verifyingTheEmailReloadsTheProfile() = runBlocking<Unit> {
        tokens.save("access", "refresh")
        val me = """{"id":"u1","email":"an@example.com","emailVerified":false,"displayName":"An","systemRole":"USER"}"""
        server.enqueue(MockResponse().setBody(me))
        repository.load()
        assertEquals(false, repository.profile.value?.emailVerified)

        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(MockResponse().setBody(me.replace("false", "true")))
        assertTrue(repository.verifyEmail("ABCDEFGH") is ApiResult.Success)
        server.takeRequest(5, TimeUnit.SECONDS)
        val sent = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        assertEquals("/api/v1/auth/verify-email", sent.path)
        assertEquals("""{"email":"an@example.com","code":"ABCDEFGH"}""", sent.body.readUtf8())
        assertEquals(true, repository.profile.value?.emailVerified)
    }

    @Test
    fun aNewSessionDropsThePreviousUsersProfile() = runBlocking<Unit> {
        tokens.save("access-a", "refresh-a")
        respondMe("An")
        repository.load()
        tokens.save("access-b", "refresh-b")
        respondMe("Bình")

        assertEquals("Bình", (repository.load() as ApiResult.Success).value?.displayName)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun logoutEndsTheServerSessionAndSignsOut() = runBlocking<Unit> {
        tokens.save("access", "refresh-token")
        respondMe("Minh")
        repository.load()
        server.takeRequest(5, TimeUnit.SECONDS)
        server.enqueue(MockResponse().setResponseCode(204))

        repository.logout()

        val request = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        assertEquals("POST", request.method)
        assertEquals("/api/v1/auth/logout", request.path)
        assertEquals(json.parseToJsonElement("""{"refreshToken":"refresh-token"}"""), json.parseToJsonElement(request.body.readUtf8()))
        assertNull(request.getHeader("Authorization"))
        assertFalse(tokens.isSignedIn.first())
        assertNull(repository.profile.value)
    }

    @Test
    fun logoutSignsOutEvenWhenTheServerCannotBeReached() = runBlocking<Unit> {
        tokens.save("access", "refresh-token")
        assertTrue(tokens.isSignedIn.first())
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))

        repository.logout()

        assertFalse(tokens.isSignedIn.first())
    }

    @Test
    fun uploadAvatarSendsMultipartFileWithoutRoomId() = runBlocking<Unit> {
        tokens.save("access", "refresh")
        server.enqueue(
            MockResponse().setResponseCode(201).setHeader("Content-Type", "application/json").setBody(
                """{"id":"file-1","mimeType":"image/png","sizeBytes":4}""",
            ),
        )

        val result = repository.uploadAvatar(byteArrayOf(1, 2, 3, 4), "avatar.png", "image/png")

        assertEquals("file-1", (result as ApiResult.Success).value?.id)
        val request = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        assertEquals("POST", request.method)
        assertEquals("/api/v1/files", request.path)
        assertEquals("Bearer access", request.getHeader("Authorization"))
        val body = request.body.readUtf8()
        assertTrue(body.contains("""name="file"; filename="avatar.png""""))
        assertFalse(body.contains("""name="roomId""""))
    }

    @Test
    fun updateProfilePatchesMeAndRefreshesViaGetMe() = runBlocking<Unit> {
        tokens.save("access", "refresh")
        respondMe("Minh Updated", "/api/v1/files/file-1/content?expires=123&signature=abc")
        respondMe("Minh Updated", "/api/v1/files/file-1/content?expires=456&signature=def")

        val result = repository.updateProfile(displayName = "Minh Updated", avatarFileId = "file-1")

        assertTrue(result is ApiResult.Success)
        val patchReq = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        assertEquals("PATCH", patchReq.method)
        assertEquals("/api/v1/me", patchReq.path)
        assertEquals(
            json.parseToJsonElement("""{"displayName":"Minh Updated","avatarFileId":"file-1"}"""),
            json.parseToJsonElement(patchReq.body.readUtf8()),
        )
        val getReq = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        assertEquals("GET", getReq.method)
        assertEquals("/api/v1/me", getReq.path)
        assertEquals("Minh Updated", repository.profile.value?.displayName)
        assertEquals("/api/v1/files/file-1/content?expires=456&signature=def", repository.profile.value?.avatarUrl)
    }

    private fun respondMe(name: String, avatarUrl: String? = null) {
        val avatarJson = if (avatarUrl == null) "null" else "\"$avatarUrl\""
        server.enqueue(
            MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(
                """{"id":"user-1","email":"minh@example.com","displayName":"$name","avatarUrl":$avatarJson,"systemRole":"USER"}""",
            ),
        )
    }
}
