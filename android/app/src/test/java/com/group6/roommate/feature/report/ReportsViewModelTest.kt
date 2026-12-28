package com.group6.roommate.feature.report

import com.group6.roommate.core.network.ApiCall
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class ReportsViewModelTest {
    @get:Rule val server = MockWebServer()
    private val fakeServer = FakeReportsServer()
    private val fixedToday = LocalDate.of(2026, 12, 29)

    @Before
    fun setUp() {
        server.dispatcher = fakeServer
    }

    @Test
    fun opensCurrentMonthDisablesNextAndStepsBackAndForward() = runBlocking<Unit> {
        val model = createViewModel(this)
        model.open("room-1")
        val loaded = model.await { !it.loading && it.summary != null }

        assertEquals(ReportPeriod.MONTH, loaded.period)
        assertEquals(1_500_000L, loaded.summary?.total)
        assertFalse(loaded.canStepNext)
        assertTrue(loaded.canExport)

        // Stepping forward at current period is a no-op
        val requestsBefore = fakeServer.requestCount
        model.stepNext()
        delay(50)
        assertEquals(requestsBefore, fakeServer.requestCount)

        // Step back to November 2026
        model.stepPrevious()
        val prev = model.await { !it.loading && it.anchorDate == LocalDate.of(2026, 11, 29) }
        assertTrue(prev.canStepNext)
        assertEquals("2026-11-01", prev.summary?.from)

        // Step back forward to December 2026
        model.stepNext()
        val back = model.await { !it.loading && it.anchorDate == fixedToday }
        assertFalse(back.canStepNext)
    }

    @Test
    fun switchingPeriodCancelsSlowInFlightRequest() = runBlocking<Unit> {
        val model = createViewModel(this)
        fakeServer.delayPeriod = "MONTH"
        fakeServer.delayMs = 400

        model.open("room-1")
        delay(80)
        model.selectPeriod(ReportPeriod.YEAR)

        val state = model.await { !it.loading && it.summary?.period == ReportPeriod.YEAR }
        delay(500)

        assertEquals(ReportPeriod.YEAR, model.state.value.period)
        assertEquals(ReportPeriod.YEAR, model.state.value.summary?.period)
        assertEquals(4, state.summary?.trend?.size)
    }

    @Test
    fun emptyPeriodDisablesExportAndNetworkErrorRecoversOnRetry() = runBlocking<Unit> {
        val model = createViewModel(this)
        fakeServer.returnEmpty = true
        model.open("room-1")

        val empty = model.await { !it.loading && it.summary != null }
        assertEquals(0L, empty.summary?.total)
        assertFalse(empty.canExport)

        // Trigger HTTP 500 error then retry
        fakeServer.returnEmpty = false
        fakeServer.failNext = true
        model.stepPrevious()

        val errored = model.await { !it.loading && it.error != null }
        assertNotNull(errored.error)
        assertFalse(errored.canExport)

        fakeServer.failNext = false
        model.retry()
        val recovered = model.await { !it.loading && it.error == null && it.summary != null }
        assertNull(recovered.error)
        assertTrue(recovered.canExport)
    }

    private suspend fun ReportsViewModel.await(ready: (ReportsUiState) -> Boolean) =
        withTimeout(5_000) { state.first(ready) }

    private fun createViewModel(test: CoroutineScope): ReportsViewModel {
        val json = Json { ignoreUnknownKeys = true }
        val retrofit = Retrofit.Builder()
            .baseUrl(server.url("/api/v1/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
        return ReportsViewModel(
            repo = ReportsRepository(retrofit, ApiCall(json)),
            scopeOverride = CoroutineScope(test.coroutineContext + SupervisorJob()),
            todayProvider = { fixedToday },
        )
    }

    private class FakeReportsServer : Dispatcher() {
        @Volatile var delayPeriod: String? = null
        @Volatile var delayMs: Long = 0
        @Volatile var returnEmpty: Boolean = false
        @Volatile var failNext: Boolean = false
        @Volatile var requestCount: Int = 0

        override fun dispatch(request: RecordedRequest): MockResponse {
            requestCount++
            if (failNext) {
                return MockResponse().setResponseCode(500)
                    .setBody("""{"statusCode":500,"message":"Server Error"}""")
            }
            val url = request.requestUrl!!
            val period = url.queryParameter("period") ?: "MONTH"
            val date = url.queryParameter("date") ?: "2026-12-29"
            val ym = date.substring(0, 7)
            val from = if (period == "YEAR") "${date.substring(0, 4)}-01-01" else "$ym-01"
            val to = if (period == "YEAR") "${date.substring(0, 4)}-12-31" else "$ym-30"

            val body = if (returnEmpty) {
                """{
                    "period":"$period","from":"$from","to":"$to",
                    "total":0,"previousTotal":0,"changePercent":null,
                    "byCategory":[],"byMember":[],"trend":[
                        {"from":"$from","to":"$to","total":0}
                    ]
                }"""
            } else if (period == "YEAR") {
                """{
                    "period":"YEAR","from":"$from","to":"$to",
                    "total":20000000,"previousTotal":18000000,"changePercent":11,
                    "byCategory":[{"category":"RENT","amount":20000000}],
                    "byMember":[{"member":{"memberId":"m1","displayName":"An","avatarUrl":null,"active":true},"paid":20000000,"share":20000000}],
                    "trend":[
                        {"from":"2026-01-01","to":"2026-03-31","total":5000000},
                        {"from":"2026-04-01","to":"2026-06-30","total":5000000},
                        {"from":"2026-07-01","to":"2026-09-30","total":5000000},
                        {"from":"2026-10-01","to":"2026-12-31","total":5000000}
                    ]
                }"""
            } else {
                """{
                    "period":"$period","from":"$from","to":"$to",
                    "total":1500000,"previousTotal":1000000,"changePercent":50,
                    "byCategory":[{"category":"RENT","amount":900000},{"category":"FOOD","amount":600000}],
                    "byMember":[{"member":{"memberId":"m1","displayName":"An","avatarUrl":null,"active":true},"paid":1500000,"share":1500000}],
                    "trend":[
                        {"from":"2026-11-01","to":"2026-11-30","total":1000000},
                        {"from":"$from","to":"$to","total":1500000}
                    ]
                }"""
            }
            val response = MockResponse().setBody(body)
            return if (period == delayPeriod && delayMs > 0) {
                response.setHeadersDelay(delayMs, TimeUnit.MILLISECONDS)
            } else {
                response
            }
        }
    }
}
