package com.group6.roommate.feature.notification

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.core.network.ApiResult
import java.io.IOException
import javax.inject.Inject
import kotlinx.serialization.Serializable
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.HTTP
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

/** Unread counts on the bottom-bar tabs. The server sends 100 for "more than 99". */
@Serializable
internal data class RoomBadges(
    val chat: Int = 0,
    val expenses: Int = 0,
    val chores: Int = 0,
    val home: Int = 0,
    val room: Int = 0,
)

/** The tab a notification belongs to; matches the server's `category`. */
internal enum class NotificationCategory(val key: String) {
    Chat("chat"),
    Expenses("expenses"),
    Chores("chores"),
    Home("home"),
    Room("room");

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key }
    }
}

@Serializable
internal data class AppNotification(
    val id: String,
    val roomId: String? = null,
    val type: String,
    val category: String,
    val title: String,
    val body: String,
    val data: Map<String, String> = emptyMap(),
    val readAt: String? = null,
    val createdAt: String,
)

@Serializable
internal data class NotificationPage(val items: List<AppNotification>, val nextCursor: String?)

@Serializable
private data class DeviceInput(val token: String)

@Serializable
private data class MarkReadInput(
    val ids: List<String>? = null,
    val roomId: String? = null,
    val category: String? = null,
)

private interface NotificationsApi {
    @GET("rooms/{roomId}/badges")
    suspend fun badges(@Path("roomId") roomId: String): Response<RoomBadges>

    @GET("me/notifications")
    suspend fun list(@Query("roomId") roomId: String, @Query("cursor") cursor: String?): Response<NotificationPage>

    @POST("me/notifications/read")
    suspend fun markRead(@Body input: MarkReadInput): Response<Unit>

    @PUT("me/devices")
    suspend fun registerDevice(@Body input: DeviceInput): Response<Unit>

    @HTTP(method = "DELETE", path = "me/devices", hasBody = true)
    suspend fun removeDevice(@Body input: DeviceInput): Response<Unit>
}

internal class NotificationsRepository @Inject constructor(retrofit: Retrofit, private val call: ApiCall) {
    private val api = retrofit.create(NotificationsApi::class.java)

    suspend fun badges(roomId: String) = required { api.badges(roomId) }

    suspend fun list(roomId: String, cursor: String?) = required { api.list(roomId, cursor) }

    suspend fun markRead(ids: List<String>) = call { api.markRead(MarkReadInput(ids = ids)) }

    /** Marks a whole room read, or only one tab of it. */
    suspend fun markRoomRead(roomId: String, category: NotificationCategory? = null) =
        call { api.markRead(MarkReadInput(roomId = roomId, category = category?.key)) }

    suspend fun registerDevice(token: String) = call { api.registerDevice(DeviceInput(token)) }

    suspend fun removeDevice(token: String) = call { api.removeDevice(DeviceInput(token)) }

    private suspend fun <T : Any> required(request: suspend () -> Response<T>): ApiResult<T> =
        when (val result = call(request)) {
            is ApiResult.Success -> result.value?.let { ApiResult.Success(it) }
                ?: ApiResult.NetworkError(IOException("Empty notifications response"))
            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        }
}
