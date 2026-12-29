package com.group6.roommate.feature.admin

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import java.io.IOException
import javax.inject.Inject
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

@Serializable
internal enum class ReportTarget {
    @SerialName("MESSAGE") Message,
    @SerialName("ANNOUNCEMENT") Announcement,
    @SerialName("USER") User,
    @SerialName("ROOM") Room,
}

@Serializable
internal enum class ReportReason {
    @SerialName("SPAM") Spam,
    @SerialName("HARASSMENT") Harassment,
    @SerialName("INAPPROPRIATE") Inappropriate,
    @SerialName("SCAM") Scam,
    @SerialName("OTHER") Other,
}

@Serializable
internal enum class ReportStatus {
    @SerialName("OPEN") Open,
    @SerialName("RESOLVED") Resolved,
    @SerialName("DISMISSED") Dismissed,
}

@Serializable
internal enum class ReportAction {
    @SerialName("NONE") None,
    @SerialName("CONTENT_HIDDEN") ContentHidden,
    @SerialName("USER_LOCKED") UserLocked,
}

@Serializable
internal enum class AccountStatus {
    @SerialName("ACTIVE") Active,
    @SerialName("LOCKED") Locked,
}

@Serializable
internal data class AdminStats(
    val users: Int,
    val lockedUsers: Int,
    /** Accounts created in the last 30 days. */
    val newUsers: Int,
    val activeRooms: Int,
    val archivedRooms: Int,
    val expenses: Int,
    val payments: Int,
    val fundTransactions: Int,
    val openReports: Int,
)

@Serializable
internal data class AdminUser(
    val id: String,
    val email: String,
    val displayName: String,
    val avatarUrl: String? = null,
    val systemRole: String,
    val status: AccountStatus,
    val createdAt: String,
    val roomCount: Int,
) {
    val isAdmin get() = systemRole == "ADMIN"
}

@Serializable
internal data class AdminUserPage(val items: List<AdminUser>, val nextCursor: String? = null)

@Serializable
internal data class ReportedPerson(
    val userId: String,
    val displayName: String,
    val avatarUrl: String? = null,
    val status: AccountStatus,
)

@Serializable
internal data class ReportedContent(
    /** Whom a lock applies to: the author, the reported user or the room owner. */
    val author: ReportedPerson? = null,
    val text: String? = null,
    val photoUrls: List<String> = emptyList(),
    /** Hidden by an administrator, or deleted by its author. */
    val hidden: Boolean = false,
)

@Serializable internal data class ReportRoom(val id: String, val name: String)

@Serializable internal data class Reporter(val userId: String, val displayName: String)

@Serializable
internal data class ContentReport(
    val id: String,
    val targetType: ReportTarget,
    val reason: ReportReason,
    val detail: String? = null,
    val status: ReportStatus,
    val action: ReportAction? = null,
    val resolutionNote: String? = null,
    val createdAt: String,
    val reporter: Reporter,
    val room: ReportRoom? = null,
    val target: ReportedContent,
)

@Serializable
internal data class ContentReportPage(val items: List<ContentReport>, val nextCursor: String? = null)

@Serializable
internal data class NewContentReport(
    val targetType: ReportTarget,
    val targetId: String,
    val roomId: String,
    val reason: ReportReason,
    val detail: String? = null,
)

@Serializable internal data class CreatedReport(val id: String)

@Serializable internal data class LockAccount(val reason: String? = null)

@Serializable
internal data class ReportDecision(val status: ReportStatus, val action: ReportAction, val note: String? = null)

private interface AdminApi {
    @POST("content-reports")
    suspend fun report(@Body input: NewContentReport): Response<CreatedReport>

    @GET("admin/stats")
    suspend fun stats(): Response<AdminStats>

    @GET("admin/users")
    suspend fun users(@Query("q") query: String?, @Query("cursor") cursor: String?): Response<AdminUserPage>

    @POST("admin/users/{id}/lock")
    suspend fun lock(@Path("id") id: String, @Body input: LockAccount): Response<AdminUser>

    @POST("admin/users/{id}/unlock")
    suspend fun unlock(@Path("id") id: String): Response<AdminUser>

    @GET("admin/content-reports")
    suspend fun reports(
        @Query("status") status: String?,
        @Query("cursor") cursor: String?,
    ): Response<ContentReportPage>

    @POST("admin/content-reports/{id}/resolve")
    suspend fun resolve(@Path("id") id: String, @Body input: ReportDecision): Response<ContentReport>
}

/** F25: sending a content report, and the administrator's side of the app. */
internal class AdminRepository @Inject constructor(retrofit: Retrofit, private val apiCall: ApiCall) {
    private val api = retrofit.create(AdminApi::class.java)

    suspend fun report(input: NewContentReport) = required { api.report(input) }

    suspend fun stats() = required { api.stats() }

    suspend fun users(query: String, cursor: String? = null) =
        required { api.users(query.trim().ifEmpty { null }, cursor) }

    suspend fun lock(id: String, reason: String) =
        required { api.lock(id, LockAccount(reason.trim().ifEmpty { null })) }

    suspend fun unlock(id: String) = required { api.unlock(id) }

    /** Every report, or only the ones still waiting. */
    suspend fun reports(openOnly: Boolean, cursor: String? = null) =
        required { api.reports(if (openOnly) "OPEN" else null, cursor) }

    suspend fun resolve(id: String, decision: ReportDecision) = required { api.resolve(id, decision) }

    private suspend fun <T : Any> required(call: suspend () -> Response<T>): ApiResult<T> =
        when (val result = apiCall(call)) {
            is ApiResult.Success -> result.value?.let { ApiResult.Success(it) }
                ?: ApiResult.NetworkError(IOException("Empty admin response"))
            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        }
}
