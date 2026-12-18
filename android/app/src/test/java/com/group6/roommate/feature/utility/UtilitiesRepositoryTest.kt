package com.group6.roommate.feature.utility

import com.group6.roommate.R
import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class UtilitiesRepositoryTest {
    @get:Rule val server = MockWebServer()
    private val json = Json { ignoreUnknownKeys = true }
    private val repository by lazy {
        val retrofit = Retrofit.Builder().baseUrl(server.url("/api/v1/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
        UtilitiesRepository(retrofit, ApiCall(json))
    }

    @Test
    fun deleteUsesTheRoomAndReadingIdsAndAcceptsNoContent() = runBlocking<Unit> {
        server.enqueue(MockResponse().setResponseCode(204))
        assertTrue(repository.deleteReading("room-1", "reading-2") is ApiResult.Success)
        val request = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("DELETE", request.method)
        assertEquals("/api/v1/rooms/room-1/meter-readings/reading-2", request.path)
    }

    @Test
    fun deleteErrorsExplainPermissionAndEachConflict() = runBlocking<Unit> {
        val cases = listOf(
            Triple(403, "Only the member who recorded this reading or the room owner can delete it", R.string.utility_forbidden),
            Triple(409, "Only the latest reading can be deleted", R.string.utility_delete_latest_only),
            Triple(409, "Delete the expense of this reading first", R.string.utility_delete_expense_first),
        )
        for ((status, message, text) in cases) {
            enqueueError(status, message)
            assertEquals(text, repository.deleteReading("room-1", "reading-2").utilityError().id)
        }
    }

    @Test
    fun savingAnOlderReadingExplainsThatALaterPeriodExists() = runBlocking<Unit> {
        enqueueError(409, "A later reading already exists")
        val input = MeterInput(UtilityKind.ELECTRIC, "2026-11-01", 100.0, 200.0, "photo")
        assertEquals(
            R.string.utility_later_reading_exists,
            repository.saveReading("room-1", input).utilityError().id,
        )
    }

    @Test
    fun scanPostsKindPhotoAndPeriodAndParsesOcrResult() = runBlocking<Unit> {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """{"reading":1418.5,"rawText":"01418.5","detectedKind":"ELECTRIC","confidence":0.94,"warnings":["LOW_CONFIDENCE"],"previousEndIndex":1000.0}""",
                ),
        )
        val result = repository.scanReading(
            "room-1",
            MeterScanInput(UtilityKind.ELECTRIC, "file-1", "2026-12-01"),
        )
        assertTrue(result is ApiResult.Success)
        val scan = checkNotNull((result as ApiResult.Success).value)
        assertEquals(1418.5, scan.reading, 0.0)
        assertEquals("01418.5", scan.rawText)
        assertEquals("ELECTRIC", scan.detectedKind)
        assertEquals(0.94, scan.confidence, 0.0)
        assertEquals(listOf("LOW_CONFIDENCE"), scan.warnings)
        assertEquals(1000.0, checkNotNull(scan.previousEndIndex), 0.0)

        val request = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("POST", request.method)
        assertEquals("/api/v1/rooms/room-1/meter-readings/ocr", request.path)
        assertEquals(
            """{"kind":"ELECTRIC","photoFileId":"file-1","periodStart":"2026-12-01"}""",
            request.body.readUtf8(),
        )
    }

    private fun enqueueError(status: Int, message: String) {
        server.enqueue(MockResponse().setResponseCode(status).setBody(
            """{"statusCode":$status,"error":"Request failed","message":"$message"}""",
        ))
    }
}
