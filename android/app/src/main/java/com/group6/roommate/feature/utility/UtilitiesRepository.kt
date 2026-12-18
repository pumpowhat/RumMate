package com.group6.roommate.feature.utility

import com.group6.roommate.core.network.ApiCall
import com.group6.roommate.feature.expense.ExpenseDetail
import com.group6.roommate.feature.expense.SplitMemberInput
import com.group6.roommate.feature.expense.SplitMode
import javax.inject.Inject
import kotlinx.serialization.Serializable
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

@Serializable
internal enum class UtilityKind { ELECTRIC, WATER }

@Serializable
internal enum class PricingMode { FLAT, TIERED }

@Serializable
internal data class TariffTier(val lowerUsage: Double, val upperUsage: Double?, val unitPrice: Long)

@Serializable
internal data class TariffInput(
    val pricingMode: PricingMode,
    val effectiveFrom: String,
    val flatUnitPrice: Long? = null,
    val tiers: List<TariffTier>? = null,
)

@Serializable
internal data class UtilityTariff(
    val pricingMode: PricingMode,
    val effectiveFrom: String,
    val flatUnitPrice: Long? = null,
    val tiers: List<TariffTier>,
)

@Serializable
internal data class MeterPreviewInput(
    val kind: UtilityKind,
    val periodStart: String,
    val startIndex: Double,
    val endIndex: Double,
)

@Serializable
internal data class MeterInput(
    val kind: UtilityKind,
    val periodStart: String,
    val startIndex: Double?,
    val endIndex: Double,
    val photoFileId: String,
)

@Serializable
internal data class MeterBand(
    val tierNumber: Int,
    val lowerUsage: Double,
    val upperUsage: Double?,
    val unitPrice: Long,
    val usage: Double,
    val subtotal: Double,
)

@Serializable
internal data class MeterPreview(val usage: Double, val amount: Long, val breakdown: List<MeterBand>)

@Serializable
internal data class MeterReading(
    val id: String,
    val periodStart: String,
    val startIndex: Double,
    val endIndex: Double,
    val usage: Double,
    val amount: Long,
    val photoFileId: String,
    val expenseId: String? = null,
    val recordedByMemberId: String? = null,
)

@Serializable
internal data class MeterHistory(
    val items: List<MeterReading>,
    val canCreateExpense: Boolean,
    val canManageTariffs: Boolean,
)

@Serializable
internal data class MeterExpenseInput(val splitMode: SplitMode, val splits: List<SplitMemberInput>)

@Serializable
internal data class MeterScanInput(val kind: UtilityKind, val photoFileId: String, val periodStart: String)

@Serializable
internal data class MeterScan(
    val reading: Double,
    val rawText: String? = null,
    val detectedKind: String,
    val confidence: Double,
    val warnings: List<String> = emptyList(),
    val previousEndIndex: Double? = null,
)

private interface UtilitiesApi {
    @GET("rooms/{roomId}/tariffs")
    suspend fun tariff(@Path("roomId") roomId: String, @Query("kind") kind: UtilityKind): Response<UtilityTariff>

    @PUT("rooms/{roomId}/tariffs/{kind}")
    suspend fun saveTariff(
        @Path("roomId") roomId: String, @Path("kind") kind: UtilityKind, @Body input: TariffInput,
    ): Response<UtilityTariff>

    @GET("rooms/{roomId}/meter-readings")
    suspend fun history(@Path("roomId") roomId: String, @Query("kind") kind: UtilityKind): Response<MeterHistory>

    @POST("rooms/{roomId}/meter-readings/preview")
    suspend fun preview(@Path("roomId") roomId: String, @Body input: MeterPreviewInput): Response<MeterPreview>

    @POST("rooms/{roomId}/meter-readings/ocr")
    suspend fun scan(@Path("roomId") roomId: String, @Body input: MeterScanInput): Response<MeterScan>

    @POST("rooms/{roomId}/meter-readings")
    suspend fun saveReading(@Path("roomId") roomId: String, @Body input: MeterInput): Response<MeterReading>

    @DELETE("rooms/{roomId}/meter-readings/{id}")
    suspend fun deleteReading(@Path("roomId") roomId: String, @Path("id") id: String): Response<Unit>

    @POST("rooms/{roomId}/meter-readings/{id}/expense")
    suspend fun createExpense(
        @Path("roomId") roomId: String, @Path("id") id: String, @Body input: MeterExpenseInput,
    ): Response<ExpenseDetail>
}

internal class UtilitiesRepository @Inject constructor(retrofit: Retrofit, private val call: ApiCall) {
    private val api = retrofit.create(UtilitiesApi::class.java)

    suspend fun tariff(roomId: String, kind: UtilityKind) = call { api.tariff(roomId, kind) }
    suspend fun history(roomId: String, kind: UtilityKind) = call { api.history(roomId, kind) }
    suspend fun preview(roomId: String, input: MeterPreviewInput) = call { api.preview(roomId, input) }
    suspend fun scanReading(roomId: String, input: MeterScanInput) = call { api.scan(roomId, input) }
    suspend fun saveTariff(roomId: String, kind: UtilityKind, input: TariffInput) = call { api.saveTariff(roomId, kind, input) }
    suspend fun saveReading(roomId: String, input: MeterInput) = call { api.saveReading(roomId, input) }
    suspend fun deleteReading(roomId: String, id: String) = call { api.deleteReading(roomId, id) }
    suspend fun createExpense(roomId: String, id: String, input: MeterExpenseInput) = call { api.createExpense(roomId, id, input) }
}
