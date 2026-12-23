package com.group6.roommate.feature.chore

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import java.time.LocalTime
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

class RotationsRepositoryTest {
    @get:Rule val server = MockWebServer()
    private val json = Json { ignoreUnknownKeys = true }
    private val rotations by lazy {
        val retrofit = Retrofit.Builder().baseUrl(server.url("/api/v1/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
        RotationsRepository(retrofit, ApiCall(json))
    }

    @Test
    fun listsRotationsAndRosterWithWeeksQuery() = runBlocking<Unit> {
        server.enqueue(
            MockResponse().setBody(
                """{"items":[{"id":"rot1","title":"Đổ rác","priority":"HIGH","dueWeekday":2,"dueTime":"20:00","enabled":true,"members":[{"id":"m1","name":"An","position":1},{"id":"m2","name":"Bình","position":2}]}],"canAssign":true}""",
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """[{"periodStart":"2026-12-21","rotationId":"rot1","title":"Đổ rác","assignee":{"id":"m2","name":"Bình"},"dueAt":"2026-12-22T13:00:00.000Z","projected":false},{"periodStart":"2026-12-28","rotationId":"rot1","title":"Đổ rác","assignee":null,"dueAt":"2026-12-29T13:00:00.000Z","projected":true}]""",
            ),
        )

        val listResult = rotations.list("r1") as ApiResult.Success
        val list = checkNotNull(listResult.value)
        assertTrue(list.canAssign)
        assertEquals("Đổ rác", list.items.single().title)
        assertEquals(listOf("An", "Bình"), list.items.single().members.map { it.name })

        val rosterResult = rotations.roster("r1", weeks = 4) as ApiResult.Success
        val entries = checkNotNull(rosterResult.value)
        assertEquals(2, entries.size)
        assertFalse(entries[0].projected)
        assertEquals("Bình", entries[0].assignee?.name)
        assertTrue(entries[1].projected)
        assertNull(entries[1].assignee)

        assertEquals("/api/v1/rooms/r1/rotations", server.takeRequest(2, TimeUnit.SECONDS)?.path)
        assertEquals("/api/v1/rooms/r1/rotations/roster?weeks=4", server.takeRequest(2, TimeUnit.SECONDS)?.path)
    }

    @Test
    fun postsCreateAndPatchesToggle() = runBlocking<Unit> {
        val body = """{"id":"rot1","title":"Đổ rác","priority":"NORMAL","dueWeekday":3,"dueTime":"20:30","enabled":false,"members":[{"id":"m1","name":"An","position":1}]}"""
        server.enqueue(MockResponse().setResponseCode(201).setBody(body))
        server.enqueue(MockResponse().setResponseCode(200).setBody(body))

        rotations.create(
            "r1",
            CreateRotationInput("Đổ rác", null, ChorePriority.NORMAL, 3, "20:30", listOf("m1")),
        )
        rotations.toggle("r1", "rot1", enabled = false)

        val createReq = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("POST", createReq.method)
        assertEquals("/api/v1/rooms/r1/rotations", createReq.path)
        assertEquals(
            json.parseToJsonElement("""{"title":"Đổ rác","priority":"NORMAL","dueWeekday":3,"dueTime":"20:30","memberIds":["m1"]}"""),
            json.parseToJsonElement(createReq.body.readUtf8()),
        )

        val toggleReq = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("PATCH", toggleReq.method)
        assertEquals("/api/v1/rooms/r1/rotations/rot1", toggleReq.path)
        assertEquals(
            json.parseToJsonElement("""{"enabled":false}"""),
            json.parseToJsonElement(toggleReq.body.readUtf8()),
        )
    }

    @Test
    fun draftValidatesTitleAndMembersAndReordersQueue() {
        val empty = RotationDraft()
        assertFalse(empty.valid)
        assertFalse(empty.copy(title = "Đổ rác").valid)
        assertFalse(empty.copy(memberIds = listOf("a")).valid)

        val ready = RotationDraft(
            title = "  Đổ rác  ",
            dueWeekday = 2,
            dueTime = LocalTime.of(19, 45),
            memberIds = listOf("a", "b", "c"),
        )
        assertTrue(ready.valid)
        assertEquals(listOf("b", "a", "c"), ready.moveMemberUp(1).memberIds)
        assertEquals(listOf("a", "c", "b"), ready.moveMemberDown(1).memberIds)
        assertEquals(listOf("a", "b", "c"), ready.moveMemberUp(0).memberIds)
        assertEquals(listOf("a", "b", "c"), ready.moveMemberDown(2).memberIds)
        assertEquals(listOf("a", "c"), ready.toggleMember("b").memberIds)
        assertEquals("19:45", ready.toCreateInput()?.dueTime)
    }
}
