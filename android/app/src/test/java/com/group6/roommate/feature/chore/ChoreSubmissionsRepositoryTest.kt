package com.group6.roommate.feature.chore

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.chat.ChatRepository
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class ChoreSubmissionsRepositoryTest {
    @get:Rule val server = MockWebServer()
    private val json = Json { ignoreUnknownKeys = true }
    private val repo by lazy {
        val retrofit = Retrofit.Builder().baseUrl(server.url("/api/v1/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
        val apiCall = ApiCall(json)
        ChoreSubmissionsRepository(retrofit, apiCall, ChatRepository(retrofit, apiCall, json))
    }

    @Test
    fun fetchesStatsDetailAndHistory() = runBlocking<Unit> {
        val subJson = """{"id":"s1","choreId":"c1","status":"PENDING","choreStatus":"SUBMITTED","photoFileId":"f1","photoUrl":"/api/v1/files/f1/content","note":"Xong rồi","reviewNote":null,"submittedAt":"2026-12-28T06:00:00.000Z","resolvedAt":null,"submitter":{"id":"m1","name":"An"},"reviewer":null}"""
        server.enqueue(
            MockResponse().setBody(
                """{"windowDays":30,"items":[{"member":{"id":"m1","name":"An"},"approved":2,"onTime":1,"rate":0.5},{"member":{"id":"m2","name":"Chi"},"approved":0,"onTime":0,"rate":null}]}""",
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """{"id":"c1","title":"Lau sàn","dueAt":"2026-12-29T13:00:00.000Z","priority":"NORMAL","status":"SUBMITTED","assignee":{"id":"m1","name":"An"},"myMemberId":"m2","canAssign":true,"canEdit":false,"canSubmit":false,"canReview":true,"latestSubmission":$subJson}""",
            ),
        )
        server.enqueue(MockResponse().setBody("[$subJson]"))

        val stats = checkNotNull((repo.stats("r1") as ApiResult.Success).value)
        assertEquals(30, stats.windowDays)
        assertEquals(0.5, stats.items[0].rate ?: 0.0, 0.001)
        assertNull(stats.items[1].rate)

        val detail = checkNotNull((repo.detail("r1", "c1") as ApiResult.Success).value)
        assertTrue(detail.canReview)
        assertEquals("s1", detail.latestSubmission?.id)

        val history = checkNotNull((repo.submissions("r1", "c1") as ApiResult.Success).value)
        assertEquals(1, history.size)
        assertEquals("Xong rồi", history[0].note)

        assertEquals("/api/v1/rooms/r1/chores/stats", server.takeRequest(2, TimeUnit.SECONDS)?.path)
        assertEquals("/api/v1/rooms/r1/chores/c1", server.takeRequest(2, TimeUnit.SECONDS)?.path)
        assertEquals("/api/v1/rooms/r1/chores/c1/submissions", server.takeRequest(2, TimeUnit.SECONDS)?.path)
    }

    @Test
    fun submitsApprovesRequestsRedoAndHandles409() = runBlocking<Unit> {
        val pendingJson = """{"id":"s1","choreId":"c1","status":"PENDING","choreStatus":"SUBMITTED","photoFileId":"f1","photoUrl":"/api/v1/files/f1/content","submittedAt":"2026-12-28T06:00:00.000Z","submitter":{"id":"m1","name":"An"}}"""
        val redoJson = """{"id":"s1","choreId":"c1","status":"REJECTED","choreStatus":"TODO","photoFileId":"f1","photoUrl":"/api/v1/files/f1/content","reviewNote":"Chưa sạch","submittedAt":"2026-12-28T06:00:00.000Z","resolvedAt":"2026-12-28T07:00:00.000Z","submitter":{"id":"m1","name":"An"},"reviewer":{"id":"m2","name":"Chi"}}"""
        server.enqueue(MockResponse().setResponseCode(201).setBody(pendingJson))
        server.enqueue(MockResponse().setResponseCode(409).setBody("""{"statusCode":409,"error":"Conflict","message":"Submission has already been processed"}"""))
        server.enqueue(MockResponse().setBody(redoJson))

        val created = checkNotNull((repo.submit("r1", "c1", SubmitChoreInput("f1", "Ghi chú")) as ApiResult.Success).value)
        assertEquals(ChoreStatus.SUBMITTED, created.choreStatus)

        val conflict = repo.approve("r1", "c1", "s1") as ApiResult.HttpError
        assertTrue(conflict.isProcessedConflict())

        val redone = checkNotNull((repo.redo("r1", "c1", "s1", "Chưa sạch") as ApiResult.Success).value)
        assertEquals(SubmissionStatus.REJECTED, redone.status)
        assertEquals(ChoreStatus.TODO, redone.choreStatus)
        assertEquals("Chưa sạch", redone.reviewNote)

        val subReq = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("POST", subReq.method)
        assertEquals("/api/v1/rooms/r1/chores/c1/submissions", subReq.path)
        assertEquals("/api/v1/rooms/r1/chores/c1/submissions/s1/approve", server.takeRequest(2, TimeUnit.SECONDS)?.path)
        val redoReq = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("POST", redoReq.method)
        assertEquals("""{"reviewNote":"Chưa sạch"}""", redoReq.body.readUtf8())
    }
}
