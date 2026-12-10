package com.group6.roommate.feature.balance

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
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BalancesRepositoryTest {
    @get:Rule val server = MockWebServer()
    @get:Rule val folder = TemporaryFolder()

    private val storageScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val json = Json { ignoreUnknownKeys = true }
    private val tokens by lazy {
        TokenStore(PreferenceDataStoreFactory.create(scope = storageScope) {
            folder.root.resolve("test-balance-session.preferences_pb")
        })
    }
    private val balances by lazy {
        BalancesRepository(createApiRetrofit(server.url("/api/v1/"), tokens, json), ApiCall(json))
    }

    @After
    fun stopStorage() = storageScope.cancel()

    @Test
    fun readsBalancesAndSuggestedTransfers() = runBlocking<Unit> {
        tokens.save("test-access", "test-refresh")
        jsonResponse(
            """{"myMemberId":"m2","myNet":-40000,"items":[
              {"memberId":"m1","displayName":"An","avatarUrl":null,"net":40000,"active":true},
              {"memberId":"m2","displayName":"Bình","avatarUrl":null,"net":-40000,"active":true}]}""",
        )
        jsonResponse(
            """{"transfers":[{"from":{"memberId":"m2","displayName":"Bình","avatarUrl":null},
              "to":{"memberId":"m1","displayName":"An","avatarUrl":null},"amount":40000}]}""",
        )

        assertEquals(
            ApiResult.Success(Balances("m2", -40_000, listOf(
                MemberBalance("m1", "An", null, 40_000, true),
                MemberBalance("m2", "Bình", null, -40_000, true),
            ))),
            balances.balances("r1"),
        )
        assertEquals(
            ApiResult.Success(SettleUp(listOf(
                SuggestedTransfer(BalanceMember("m2", "Bình"), BalanceMember("m1", "An"), 40_000),
            ))),
            balances.settleUp("r1"),
        )
        assertEquals("/api/v1/rooms/r1/balances", server.takeRequest(5, TimeUnit.SECONDS)?.path)
        assertEquals("/api/v1/rooms/r1/balances/settle-up", server.takeRequest(5, TimeUnit.SECONDS)?.path)
    }

    @Test
    fun readsEntriesAndPassesTheCursor() = runBlocking<Unit> {
        tokens.save("test-access", "test-refresh")
        jsonResponse(
            """{"items":[
              {"kind":"PAYMENT","id":"p1","title":"An","date":"2026-12-09","effect":60000,"amount":60000,"paidByMember":false},
              {"kind":"EXPENSE","id":"e1","title":"Đi chợ","date":"2026-12-06","effect":-100000,"amount":300000,"paidByMember":false}],
              "nextCursor":"abc"}""",
        )

        val page = balances.details("r1", "m2", cursor = "prev")

        assertEquals(
            ApiResult.Success(BalanceEntryPage(listOf(
                BalanceEntry(BalanceEntryKind.Payment, "p1", "An", "2026-12-09", 60_000, 60_000),
                BalanceEntry(BalanceEntryKind.Expense, "e1", "Đi chợ", "2026-12-06", -100_000, 300_000),
            ), "abc")),
            page,
        )
        assertEquals(
            "/api/v1/rooms/r1/balances/m2/details?cursor=prev&limit=20",
            server.takeRequest(5, TimeUnit.SECONDS)?.path,
        )
    }

    @Test
    fun reportsAFormerMemberAsForbidden() = runBlocking<Unit> {
        tokens.save("test-access", "test-refresh")
        jsonResponse("""{"statusCode":403,"error":"Forbidden","message":"Not a member of this room"}""", 403)

        val result = balances.balances("r1")

        assertEquals(403, (result as ApiResult.HttpError).statusCode)
        assertEquals(R_FORBIDDEN, balanceError(result))
    }

    private fun jsonResponse(body: String, statusCode: Int = 200) {
        server.enqueue(MockResponse().setResponseCode(statusCode).setHeader("Content-Type", "application/json").setBody(body))
    }

    private companion object {
        val R_FORBIDDEN = com.group6.roommate.R.string.balance_error_forbidden
    }
}
