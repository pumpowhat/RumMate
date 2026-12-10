package com.group6.roommate.feature.announcement

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatRepository
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class AnnouncementsRepositoryTest {
    @get:Rule val server = MockWebServer()
    private val json = Json { ignoreUnknownKeys = true }
    private val announcements by lazy {
        val retrofit = Retrofit.Builder().baseUrl(server.url("/api/v1/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
        val call = ApiCall(json)
        AnnouncementsRepository(retrofit, call, ChatRepository(retrofit, call, json))
    }

    private val feed = "/api/v1/rooms/r1/announcements"
    private val post = """{
        "id":"a1","title":null,"body":"Notice","imageFileId":null,"pinnedAt":null,
        "createdAt":"2026-12-09T00:00:00Z","author":{"displayName":"An","avatarUrl":null},
        "readCount":1,"readerTotal":2,"readByMe":true,"canEdit":false,"canDelete":true,"canPin":true
    }"""

    @Test
    fun usesTheFeedCursorAndReadsTheServerPermissions() = runBlocking<Unit> {
        jsonResponse("""{"items":[$post],"nextCursor":"page.two"}""")
        jsonResponse("""[{"displayName":"Bình","avatarUrl":null,"readAt":"2026-12-09T00:02:00Z"}]""")
        val page = (announcements.list("r1", "page.one") as ApiResult.Success).value
        val item = page.items.single()
        assertEquals("page.two", page.nextCursor)
        assertEquals(listOf(false, true, true), listOf(item.canEdit, item.canDelete, item.canPin))
        assertEquals(1 to 2, item.readCount to item.readerTotal)
        assertEquals("Bình", (announcements.readers("r1", "a1") as ApiResult.Success).value.single().displayName)
        request("GET", "$feed?cursor=page.one")
        request("GET", "$feed/a1/readers")
    }

    @Test
    fun explicitlyClearsOptionalFieldsAndUsesTheIdempotentActions() = runBlocking<Unit> {
        jsonResponse(post)
        repeat(4) { server.enqueue(MockResponse().setResponseCode(204)) }
        assertEquals("a1", (announcements.save("r1", "a1", AnnouncementInput(null, "Notice", null)) as ApiResult.Success).value.id)
        assertEquals(ApiResult.Success(null), announcements.setPinned("r1", "a1", true))
        assertEquals(ApiResult.Success(null), announcements.setPinned("r1", "a1", false))
        assertEquals(ApiResult.Success(null), announcements.markRead("r1", "a1"))
        assertEquals(ApiResult.Success(null), announcements.delete("r1", "a1"))

        val patch = request("PATCH", "$feed/a1").body.readUtf8()
        assertEquals(json.parseToJsonElement("""{"title":null,"body":"Notice","imageFileId":null}"""), json.parseToJsonElement(patch))
        request("POST", "$feed/a1/pin")
        request("DELETE", "$feed/a1/pin")
        request("POST", "$feed/a1/read")
        request("DELETE", "$feed/a1")
    }

    private fun jsonResponse(body: String) {
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(body))
    }

    private fun request(method: String, path: String): RecordedRequest {
        val request = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        assertEquals(method, request.method)
        assertEquals(path, request.path)
        return request
    }
}
