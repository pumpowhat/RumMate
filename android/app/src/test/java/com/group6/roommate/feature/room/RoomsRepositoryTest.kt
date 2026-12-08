package com.group6.roommate.feature.room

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
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RoomsRepositoryTest {
    @get:Rule val server = MockWebServer()
    @get:Rule val folder = TemporaryFolder()

    private val storageScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val json = Json { ignoreUnknownKeys = true }
    private val tokens by lazy {
        TokenStore(PreferenceDataStoreFactory.create(scope = storageScope) {
            folder.root.resolve("test-room-session.preferences_pb")
        })
    }
    private val rooms by lazy {
        val directory = RoomDirectoryCache(PreferenceDataStoreFactory.create(scope = storageScope) {
            folder.root.resolve("test-room-directory.preferences_pb")
        }, tokens, json)
        RoomsRepository(createApiRetrofit(server.url("/api/v1/"), tokens, json), ApiCall(json), directory)
    }

    @After
    fun stopStorage() = storageScope.cancel()

    @Test
    fun loadsRoomPickerAndOverviewWithBearerToken() = runBlocking<Unit> {
        tokens.save("test-access", "test-refresh")
        jsonResponse("""[{"id":"r1","name":"Phòng 302","role":"OWNER","memberCount":1,"maxMembers":4}]""")
        jsonResponse("""{"id":"r1","name":"Phòng 302","address":null,"memberCount":1,"maxMembers":4,"owner":{"id":"m1"}}""")
        jsonResponse("""[{"id":"m1","displayName":"Minh","role":"OWNER","joinedAt":"2026-12-01T00:00:00.000Z"}]""")

        assertEquals(
            ApiResult.Success(listOf(RoomSummary("r1", "Phòng 302", RoomRole.Owner, 1, 4))),
            rooms.list(),
        )
        assertEquals(
            ApiResult.Success(RoomOverview(
                RoomDetails("r1", "Phòng 302", null, 4, 1),
                listOf(RoomMember("m1", "Minh", RoomRole.Owner, "2026-12-01T00:00:00.000Z")),
            )),
            rooms.overview("r1"),
        )
        nextRequest("GET", "/api/v1/me/rooms")
        nextRequest("GET", "/api/v1/rooms/r1")
        nextRequest("GET", "/api/v1/rooms/r1/members")
    }

    @Test
    fun serializesCreateAndEditAndHandlesArchiveWithoutABody() = runBlocking<Unit> {
        tokens.save("test-access", "test-refresh")
        jsonResponse("""{"id":"r1","name":"Phòng 302","membership":{"role":"OWNER"}}""", 201)
        jsonResponse("""{"id":"r1","name":"Phòng 303"}""")
        server.enqueue(MockResponse().setResponseCode(409).setBody(
            """{"statusCode":409,"error":"Conflict","message":"The room fund must be settled first"}""",
        ))
        server.enqueue(MockResponse().setResponseCode(204))

        val create = RoomInput("Phòng 302", "64 Nguyễn Huệ", 4)
        val edit = RoomInput("Phòng 303", null, 5)
        assertEquals(ApiResult.Success(SavedRoom("r1", "Phòng 302")), rooms.save(null, create))
        assertEquals(ApiResult.Success(SavedRoom("r1", "Phòng 303")), rooms.save("r1", edit))
        assertEquals(409, (rooms.archive("r1") as ApiResult.HttpError).statusCode)
        assertEquals(ApiResult.Success(null), rooms.archive("r1"))

        assertEquals(create, json.decodeFromString<RoomInput>(nextRequest("POST", "/api/v1/rooms").body.readUtf8()))
        val editJson = json.parseToJsonElement(nextRequest("PATCH", "/api/v1/rooms/r1").body.readUtf8()).jsonObject
        assertEquals(JsonNull, editJson["address"])
        nextRequest("DELETE", "/api/v1/rooms/r1")
        nextRequest("DELETE", "/api/v1/rooms/r1")
    }

    @Test
    fun fallsBackToTheCachedRoomsOnlyForTheCurrentSession() = runBlocking<Unit> {
        tokens.save("test-access", "test-refresh")
        jsonResponse("""[{"id":"r1","name":"Phòng 302","role":"MEMBER","memberCount":2,"maxMembers":4}]""")
        val online = rooms.list()
        assertTrue(online is ApiResult.Success)

        server.shutdown()
        assertEquals(online, rooms.list())
        tokens.save("another-access", "another-refresh")
        assertTrue(rooms.list() is ApiResult.NetworkError)
    }

    private fun jsonResponse(body: String, statusCode: Int = 200) {
        server.enqueue(MockResponse().setResponseCode(statusCode).setHeader("Content-Type", "application/json").setBody(body))
    }

    private fun nextRequest(method: String, path: String): RecordedRequest {
        val request = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        assertEquals(method, request.method)
        assertEquals(path, request.path)
        assertEquals("Bearer test-access", request.getHeader("Authorization"))
        return request
    }
}
