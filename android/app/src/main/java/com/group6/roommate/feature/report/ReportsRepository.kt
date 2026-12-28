package com.group6.roommate.feature.report

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.expense.ExpenseCategory
import java.io.IOException
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

@Serializable
internal enum class ReportPeriod {
    @SerialName("WEEK") WEEK,
    @SerialName("MONTH") MONTH,
    @SerialName("YEAR") YEAR,
}

@Serializable
internal data class ReportCategoryItem(
    val category: ExpenseCategory,
    val amount: Long,
)

@Serializable
internal data class ReportMember(
    val memberId: String,
    val displayName: String,
    val avatarUrl: String? = null,
    val active: Boolean = true,
)

@Serializable
internal data class ReportMemberSummary(
    val member: ReportMember,
    val paid: Long,
    val share: Long,
)

@Serializable
internal data class ReportTrendPoint(
    val from: String,
    val to: String,
    val total: Long,
)

@Serializable
internal data class ReportSummary(
    val period: ReportPeriod,
    val from: String,
    val to: String,
    val total: Long,
    val previousTotal: Long,
    val changePercent: Int? = null,
    val byCategory: List<ReportCategoryItem> = emptyList(),
    val byMember: List<ReportMemberSummary> = emptyList(),
    val trend: List<ReportTrendPoint> = emptyList(),
)

internal interface ReportsApi {
    @GET("rooms/{roomId}/reports/summary")
    suspend fun summary(
        @Path("roomId") roomId: String,
        @Query("period") period: String,
        @Query("date") date: String,
    ): Response<ReportSummary>
}

internal class ReportsRepository @Inject constructor(
    retrofit: Retrofit,
    private val apiCall: ApiCall,
) {
    private val api = retrofit.create(ReportsApi::class.java)

    suspend fun summary(
        roomId: String,
        period: ReportPeriod,
        date: LocalDate,
    ): ApiResult<ReportSummary> = when (val result = apiCall { api.summary(roomId, period.name, date.toString()) }) {
        is ApiResult.Success -> result.value?.let { ApiResult.Success(it) }
            ?: ApiResult.NetworkError(IOException("Empty reports API response"))
        is ApiResult.HttpError -> result
        is ApiResult.NetworkError -> result
    }
}
