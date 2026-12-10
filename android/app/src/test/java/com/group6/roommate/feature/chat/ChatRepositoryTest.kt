package com.group6.roommate.feature.chat

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import okhttp3.MediaType.Companion.toMediaType

class ChatRepositoryTest {
    @get:Rule val server = MockWebServer()
    private val json = Json { ignoreUnknownKeys = true }
    private val chat by lazy {
        val retrofit = Retrofit.Builder().baseUrl(server.url("/api/v1/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
        ChatRepository(retrofit, ApiCall(json), json)
    }

    @Test
    fun readsOlderMessagesAndPostsText() = runBlocking<Unit> {
        response("""[{"id":"m1","type":"TEXT","createdAt":"2026-12-07T08:00:00Z","sender":{"displayName":"An"},"content":"Chào phòng"}]""")
        response("""{"id":"m2","type":"TEXT","createdAt":"2026-12-07T09:00:00Z","isMine":true,"content":"Xin chào"}""", 201)

        val older = (chat.messages("r1", before = "m2") as ApiResult.Success).value.orEmpty()
        assertEquals("An", older.single().sender?.displayName)
        val sent = (chat.sendText("r1", "Xin chào") as ApiResult.Success).value
        assertTrue(checkNotNull(sent).isMine)

        next("GET", "/api/v1/rooms/r1/messages?before=m2&limit=20")
        val posted = next("POST", "/api/v1/rooms/r1/messages").body.readUtf8()
        assertEquals(json.parseToJsonElement("""{"type":"TEXT","content":"Xin chào"}"""), json.parseToJsonElement(posted))
    }

    @Test
    fun uploadsRoomPhotoThenSendsFileIdAndResolvesRelativeLink() = runBlocking<Unit> {
        response("""{"id":"f1","mimeType":"image/jpeg","sizeBytes":5}""", 201)
        response("""{"id":"m3","type":"IMAGE","createdAt":"2026-12-07T09:00:00Z","attachments":[{"fileId":"f1"}]}""", 201)
        response("""{"url":"/api/v1/files/f1/content?signature=test","expiresAt":"2026-12-07T09:05:00Z"}""")

        val progress = mutableListOf<Float>()
        val photo = (chat.upload("r1", "bytes".encodeToByteArray()) { progress.add(it) } as ApiResult.Success).value
        assertEquals("f1", photo?.id)
        assertEquals(listOf(1f), progress)
        val sent = (chat.sendImage("r1", "f1") as ApiResult.Success).value
        assertEquals("f1", sent?.attachments?.single()?.fileId)
        assertEquals(server.url("/api/v1/files/f1/content?signature=test").toString(), chat.photoUrl("f1"))

        val multipart = next("POST", "/api/v1/files")
        assertTrue(multipart.getHeader("Content-Type").orEmpty().startsWith("multipart/form-data; boundary="))
        val parts = multipart.body.readUtf8()
        assertTrue(parts.contains("name=\"roomId\"") && parts.contains("r1"))
        assertTrue(parts.contains("name=\"file\"; filename=\"photo.jpg\"") && parts.contains("bytes"))
        val posted = next("POST", "/api/v1/rooms/r1/messages").body.readUtf8()
        assertEquals(json.parseToJsonElement("""{"type":"IMAGE","fileIds":["f1"]}""").jsonObject, json.parseToJsonElement(posted).jsonObject)
        next("GET", "/api/v1/files/f1/url")
    }

    private fun response(body: String, status: Int = 200) {
        server.enqueue(MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body))
    }

    @Test
    fun readsExpenseCardAndUsesRestForChatActions() = runBlocking<Unit> {
        response("""[{"id":"m1","type":"EXPENSE_CARD","createdAt":"2026-12-08T08:00:00.000Z","expense":{"id":"e1","title":"Tiền điện","amount":450000,"payerName":"An"}}]""")
        response("""{"memberId":"an","canPin":true,"readers":[]}""")
        response("""{"reaction":{"memberId":"an","emoji":"👍"}}""")
        response("""{"pin":null}""")
        response("""{"lastReadMessageId":"m1"}""")

        assertEquals(ChatExpense("e1", "Tiền điện", 450_000, "An"), (chat.messages("r1") as ApiResult.Success).value?.single()?.expense)
        assertTrue((chat.state("r1") as ApiResult.Success).value?.canPin == true)
        assertEquals(ChatReaction("an", "👍"), (chat.react("m1", "👍") as ApiResult.Success).value?.reaction)
        assertTrue(chat.pin("m1") is ApiResult.Success)
        assertTrue(chat.markRead("r1", "m1") is ApiResult.Success)

        next("GET", "/api/v1/rooms/r1/messages?limit=20")
        next("GET", "/api/v1/rooms/r1/messages/state")
        assertEquals("""{"emoji":"👍"}""", next("POST", "/api/v1/messages/m1/reactions").body.readUtf8())
        next("POST", "/api/v1/messages/m1/pin")
        assertEquals("""{"lastReadMessageId":"m1"}""", next("POST", "/api/v1/rooms/r1/messages/read").body.readUtf8())
    }

    private fun next(method: String, path: String): RecordedRequest {
        val request = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        assertEquals(method, request.method)
        assertEquals(path, request.path)
        return request
    }

    @Test
    fun reusesAPhotoLinkUntilItIsAboutToExpire() = runBlocking<Unit> {
        response("""{"url":"/api/v1/files/f1/content?signature=a","expiresAt":"2026-12-07T09:05:00Z"}""")
        response("""{"url":"/api/v1/files/f1/content?signature=b","expiresAt":"2026-12-07T09:10:00Z"}""")
        val early = { Instant.parse("2026-12-07T09:00:00Z") }
        val late = { Instant.parse("2026-12-07T09:04:45Z") }

        val first = chat.photoUrl("f1", early)
        assertEquals(first, chat.photoUrl("f1", early))
        assertEquals(1, server.requestCount)
        assertTrue(checkNotNull(chat.photoUrl("f1", late)).endsWith("signature=b"))
        assertEquals(2, server.requestCount)
    }
}
