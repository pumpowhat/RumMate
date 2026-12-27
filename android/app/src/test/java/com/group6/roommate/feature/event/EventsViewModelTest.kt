package com.group6.roommate.feature.event

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.group6.roommate.R
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.feature.chat.ChatRepository
import java.time.YearMonth
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class EventsViewModelTest {
    @get:Rule val server = MockWebServer()
    private val room = FakeEventsServer()

    @Before
    fun setUp() {
        server.dispatcher = room
    }

    @Test
    fun switchingMonthCancelsStaleResponseAndUpdatesEvents() = runBlocking<Unit> {
        val model = createViewModel(this)
        val firstMonth = model.state.value.month
        val nextMonth = firstMonth.plusMonths(1)

        room.delayMonth = firstMonth.toString()
        room.delayMs = 400
        model.open("room-1")
        delay(80)
        model.showMonth(nextMonth)

        val state = model.await { it.loadedMonth == nextMonth && !it.loading }
        delay(500)

        assertEquals(nextMonth, model.state.value.month)
        assertEquals(nextMonth, model.state.value.loadedMonth)
        assertEquals(listOf("ev-$nextMonth"), state.items.map(EventSummary::id))
    }

    @Test
    fun toggleJoinUpdatesEventAndHandles404GoneByReloading() = runBlocking<Unit> {
        val model = createViewModel(this)
        model.open("room-1")
        val loaded = model.await { !it.loading && it.items.isNotEmpty() }
        val event = loaded.items.first()
        assertFalse(event.isJoined)

        model.toggleJoin(event)
        val joined = model.await { it.items.first().isJoined && it.busyJoinIds.isEmpty() }
        assertTrue(joined.items.first().isJoined)
        assertEquals(2, joined.items.first().participantCount)

        // Simulate deleted event returning 404 on leave
        room.goneOnJoin = true
        model.toggleJoin(joined.items.first())
        val notice = withTimeout(5_000) { model.notices.first() }
        assertEquals(R.string.event_gone, notice)
    }

    private suspend fun EventsViewModel.await(ready: (EventsCalendarState) -> Boolean) =
        withTimeout(5_000) { state.first(ready) }

    private fun createViewModel(test: CoroutineScope): EventsViewModel {
        val json = Json { ignoreUnknownKeys = true }
        val retrofit = Retrofit.Builder()
            .baseUrl(server.url("/api/v1/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
        val call = ApiCall(json)
        val noTokens = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = emptyFlow()
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) = error("unused")
        }
        return EventsViewModel(
            EventsRepository(retrofit, call),
            ChatRepository(retrofit, call, json),
            TokenStore(noTokens),
            CoroutineScope(test.coroutineContext + SupervisorJob()),
        )
    }

    private class FakeEventsServer : Dispatcher() {
        @Volatile var delayMonth: String? = null
        @Volatile var delayMs: Long = 0
        @Volatile var goneOnJoin: Boolean = false
        @Volatile var joined: Boolean = false

        override fun dispatch(request: RecordedRequest): MockResponse {
            val url = request.requestUrl!!
            if (url.encodedPath.endsWith("/join")) {
                if (goneOnJoin) return MockResponse().setResponseCode(404).setBody("""{"statusCode":404,"message":"Not Found"}""")
                joined = request.method == "POST"
                val id = url.pathSegments[url.pathSegments.size - 2]
                return MockResponse().setBody(detailJson(id, YearMonth.now(EventZone).toString(), joined))
            }
            val month = url.queryParameter("month") ?: YearMonth.now(EventZone).toString()
            val response = MockResponse().setBody(
                """{"month":"$month","myMemberId":"m1","items":[${summaryJson("ev-$month", month, joined)}]}""",
            )
            return if (month == delayMonth && delayMs > 0) {
                response.setHeadersDelay(delayMs, TimeUnit.MILLISECONDS)
            } else {
                response
            }
        }

        private fun summaryJson(id: String, month: String, isJoined: Boolean) = """{
            "id":"$id",
            "title":"Họp phòng",
            "description":null,
            "location":"Phòng khách",
            "startsAt":"$month-15T19:30:00+07:00",
            "endsAt":"$month-15T21:00:00+07:00",
            "remindBeforeMin":30,
            "creator":{"memberId":"m1","userId":"u1","displayName":"An","avatarUrl":null},
            "participantCount":${if (isJoined) 2 else 1},
            "isJoined":$isJoined,
            "canManage":true,
            "createdAt":"$month-01T10:00:00Z",
            "updatedAt":"$month-01T10:00:00Z"
        }"""

        private fun detailJson(id: String, month: String, isJoined: Boolean) =
            summaryJson(id, month, isJoined).dropLast(1) + ""","participants":[]}"""
    }
}
