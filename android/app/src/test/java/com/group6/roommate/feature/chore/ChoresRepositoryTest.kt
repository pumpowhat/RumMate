package com.group6.roommate.feature.chore

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class ChoresRepositoryTest {
    @get:Rule val server = MockWebServer()
    private val json = Json { ignoreUnknownKeys = true }
    private val chores by lazy {
        val retrofit = Retrofit.Builder().baseUrl(server.url("/api/v1/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
        ChoresRepository(retrofit, ApiCall(json))
    }
    private val chore = """{"id":"c1","title":"Laundry","dueAt":"2026-12-14T02:00:00Z","priority":"HIGH","status":"TODO","assignee":{"id":"m2","name":"Lan"}}"""

    @Test
    fun filtersByMembershipAndStatusAndUsesServerCapabilities() = runBlocking<Unit> {
        server.enqueue(MockResponse().setBody("""{"items":[$chore],"nextCursor":"next","myMemberId":"m1","canAssign":true}"""))
        val result = chores.list("r1", ChoreFilter("m2", ChoreStatus.TODO), "page2") as ApiResult.Success
        val page = checkNotNull(result.value)
        val request = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS)).requestUrl!!
        assertEquals("/api/v1/rooms/r1/chores", request.encodedPath)
        assertEquals("m2", request.queryParameter("assigneeId"))
        assertEquals("TODO", request.queryParameter("status"))
        assertEquals("page2", request.queryParameter("cursor"))
        assertEquals("Lan", page.items.single().assignee?.name)
        assertEquals("m1", page.myMemberId)
        assertEquals("next", page.nextCursor)
        assertTrue(page.canAssign)
    }

    @Test
    fun patchClearsOptionalFieldsAndOmitsAnUntouchedDeadline() = runBlocking<Unit> {
        server.enqueue(MockResponse().setBody(chore))
        server.enqueue(MockResponse().setResponseCode(204))
        chores.save("r1", "c1", ChoreInput("Laundry", null, ChorePriority.HIGH, null))
        chores.delete("r1", "c1")
        val request = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("PATCH", request.method)
        assertEquals("/api/v1/rooms/r1/chores/c1", request.path)
        assertEquals(
            json.parseToJsonElement("""{"title":"Laundry","priority":"HIGH","description":null,"assigneeMemberId":null}"""),
            json.parseToJsonElement(request.body.readUtf8()),
        )
        assertEquals("DELETE", checkNotNull(server.takeRequest(2, TimeUnit.SECONDS)).method)
    }

    @Test
    fun draftNeedsATitleAndCompleteFutureDeadline() {
        val now = Instant.parse("2026-12-13T02:00:00Z")
        val zone = ZoneId.of("Asia/Ho_Chi_Minh")
        val draft = ChoreDraft(title = "  Laundry  ", date = LocalDate.parse("2026-12-14"), time = LocalTime.of(9, 0))
        assertFalse(draft.copy(time = null).valid)
        assertNull(draft.copy(title = " ").input(now, zone))
        assertNull(draft.copy(date = LocalDate.parse("2026-12-12")).input(now, zone))
        assertEquals("2026-12-14T02:00:00Z", draft.input(now, zone)?.dueAt)
        val existing = json.decodeFromString<Chore>(chore)
        assertNull(draft.copy(source = existing).input(now, zone)?.dueAt)
    }

    @Test
    fun onlyAnUnheldRotationTurnCanBeGivenToSomeone() {
        val turn = json.decodeFromString<Chore>(chore).copy(rotationId = "rot1", assignee = ChoreAssignee("m1", "An"))
        assertTrue(ChoreDraft().canPickAssignee)
        assertTrue(ChoreDraft(source = turn.copy(rotationId = null)).canPickAssignee)
        assertFalse(ChoreDraft(source = turn).canPickAssignee)
        // Picking someone in the form must not lock the picker again.
        assertTrue(ChoreDraft(source = turn.copy(assignee = null), assigneeId = "m2").canPickAssignee)
    }
}
