package com.group6.roommate.feature.utility

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.expense.UiText
import com.group6.roommate.feature.stay.RoomZone
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmCard
import com.group6.roommate.ui.components.RmSegmented
import com.group6.roommate.ui.navigation.RoomPageColumn
import java.time.LocalDate
import java.time.YearMonth

@Composable
internal fun UtilityTariffScreen(
    roomId: String,
    kind: UtilityKind,
    onSaved: () -> Unit,
    model: UtilitiesViewModel = hiltViewModel(),
) {
    val write by model.write.collectAsStateWithLifecycle()
    var retry by remember { mutableIntStateOf(0) }
    var response by remember { mutableStateOf<ApiResult<UtilityTariff?>?>(null) }
    var hydrated by rememberSaveable { mutableStateOf(false) }
    var mode by rememberSaveable { mutableStateOf(PricingMode.FLAT) }
    var effectiveFrom by rememberSaveable { mutableStateOf(YearMonth.now(RoomZone).atDay(1).toString()) }
    var flat by rememberSaveable { mutableStateOf("") }
    var boundaries by rememberSaveable { mutableStateOf(arrayListOf("100")) }
    var prices by rememberSaveable { mutableStateOf(arrayListOf("", "")) }

    LaunchedEffect(roomId, kind, retry) {
        response = null
        val current = model.tariff(roomId, kind)
        val tariff = (current as? ApiResult.Success)?.value
        if (!hydrated && (tariff != null || current.tariffMissing())) {
            if (tariff != null) {
                val currentMonth = YearMonth.now(RoomZone)
                mode = tariff.pricingMode
                effectiveFrom = (if (tariff.effectiveFrom < currentMonth.atDay(1).toString()) currentMonth else currentMonth.plusMonths(1))
                    .atDay(1).toString()
                flat = tariff.flatUnitPrice?.toString().orEmpty()
                if (tariff.tiers.isNotEmpty()) {
                    boundaries = ArrayList(tariff.tiers.mapNotNull { it.upperUsage?.let(::inputValue) })
                    prices = ArrayList(tariff.tiers.map { it.unitPrice.toString() })
                }
            }
            hydrated = true
        }
        response = current
    }

    val result = response
    val current = (result as? ApiResult.Success)?.value
    val unit = stringResource(kind.unit())
    RoomPageColumn {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(kind.label()), style = MaterialTheme.typography.titleMedium)
            when {
                result == null -> UtilityLoading()
                current == null && !result.tariffMissing() -> UtilityRetry(result.utilityError()) { retry++ }
                else -> {
                    if (current != null) {
                        Text(
                            stringResource(R.string.utility_tariff_active_since, utilityDateLabel(current.effectiveFrom)),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    UtilityDateControl(
                        LocalDate.parse(effectiveFrom), stringResource(R.string.utility_effective_from),
                        monthOnly = false, enabled = !write.busy,
                    ) { effectiveFrom = it.toString(); model.clearError() }

                    RmSegmented(
                        listOf(stringResource(R.string.utility_flat), stringResource(R.string.utility_tiered)),
                        mode.ordinal, { if (!write.busy) { mode = PricingMode.entries[it]; model.clearError() } },
                    )
                    if (mode == PricingMode.FLAT) {
                        UtilityNumberField(
                            flat, { flat = it; model.clearError() },
                            stringResource(R.string.utility_unit_price, unit), Modifier.fillMaxWidth(),
                            enabled = !write.busy, whole = true,
                            error = if (flat.isNotBlank() && tariffPrice(flat) == null) stringResource(R.string.utility_bad_price) else null,
                        )
                    } else {
                        prices.forEachIndexed { index, price ->
                            val lower = if (index == 0) 0.0 else meterValue(boundaries.getOrNull(index - 1).orEmpty())
                            val upper = meterValue(boundaries.getOrNull(index).orEmpty())
                            val bounded = index < boundaries.size
                            RmCard(Modifier.fillMaxWidth()) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            if (lower != null && (!bounded || (upper != null && upper > lower))) {
                                                tierLabel(index + 1, lower, upper, unit)
                                            } else stringResource(R.string.utility_band, index + 1),
                                            Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                                        )
                                        if (prices.size > 1) {
                                            RmButton(
                                                stringResource(R.string.utility_remove_tier),
                                                {
                                                    boundaries = ArrayList(boundaries).apply { removeAt(index.coerceAtMost(lastIndex)) }
                                                    prices = ArrayList(prices).apply { removeAt(index) }
                                                    model.clearError()
                                                },
                                                variant = RmButtonVariant.Destructive, enabled = !write.busy,
                                            )
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        if (bounded) UtilityNumberField(
                                            boundaries[index], {
                                                boundaries = ArrayList(boundaries).apply { this[index] = it }
                                                model.clearError()
                                            },
                                            stringResource(R.string.utility_upper_limit, unit), Modifier.weight(1f),
                                            enabled = !write.busy,
                                            error = if (boundaries[index].isNotBlank() && (upper == null || (lower != null && upper <= lower))) {
                                                stringResource(R.string.utility_bad_boundary)
                                            } else null,
                                        )
                                        UtilityNumberField(
                                            price, {
                                                prices = ArrayList(prices).apply { this[index] = it }
                                                model.clearError()
                                            },
                                            stringResource(R.string.utility_unit_price, unit), Modifier.weight(1f),
                                            enabled = !write.busy, whole = true,
                                            error = if (price.isNotBlank() && tariffPrice(price) == null) stringResource(R.string.utility_bad_price) else null,
                                        )
                                    }
                                }
                            }
                        }
                        RmButton(
                            stringResource(R.string.utility_add_tier),
                            {
                                boundaries = ArrayList(boundaries).apply { add("") }
                                prices = ArrayList(prices).apply { add("") }
                                model.clearError()
                            }, variant = RmButtonVariant.Secondary, enabled = prices.size < 50 && !write.busy,
                        )
                    }
                    val input = tariffDraft(mode, effectiveFrom, flat, boundaries, prices)
                    write.error?.let { UtilityError(it) }
                    RmButton(
                        stringResource(R.string.utility_save_tariff),
                        { if (input != null) model.saveTariff(roomId, kind, input, onSaved) },
                        Modifier.fillMaxWidth(), enabled = input != null, loading = write.busy,
                    )
                }
            }
        }
    }
}

internal fun tariffDraft(
    mode: PricingMode, effectiveFrom: String, flat: String, boundaries: List<String>, prices: List<String>,
): TariffInput? {
    if (mode == PricingMode.FLAT) {
        val price = tariffPrice(flat) ?: return null
        return TariffInput(mode, effectiveFrom, flatUnitPrice = price)
    }
    var previous = 0.0
    val tiers = prices.mapIndexed { index, price ->
        val upper = if (index == boundaries.size) null else meterValue(boundaries[index]) ?: return null
        if (upper != null && upper <= previous) return null
        val tier = TariffTier(previous, upper, tariffPrice(price) ?: return null)
        if (upper != null) previous = upper
        tier
    }
    return TariffInput(mode, effectiveFrom, tiers = tiers)
}

private fun utilityDateLabel(date: String): String {
    val (year, month, day) = date.split('-')
    return "$day/$month/$year"
}
