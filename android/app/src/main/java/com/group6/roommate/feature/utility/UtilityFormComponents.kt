package com.group6.roommate.feature.utility

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.group6.roommate.R
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmTextField
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UtilityDateControl(
    value: LocalDate, label: String, monthOnly: Boolean, enabled: Boolean, onChange: (LocalDate) -> Unit,
) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val formatted = value.format(DateTimeFormatter.ofPattern(if (monthOnly) "MM/yyyy" else "dd/MM/yyyy"))
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium)
        RmButton(formatted, { picking = true }, variant = RmButtonVariant.Secondary, enabled = enabled)
    }
    if (picking) {
        val state = rememberDatePickerState(initialSelectedDateMillis = value.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let {
                        val day = Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate()
                        onChange(if (monthOnly) day.withDayOfMonth(1) else day)
                    }
                    picking = false
                }) { Text(stringResource(R.string.utility_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { picking = false }) { Text(stringResource(R.string.utility_cancel)) }
            },
        ) { DatePicker(state) }
    }
}

@Composable
internal fun UtilityNumberField(
    value: String, onValue: (String) -> Unit, label: String, modifier: Modifier = Modifier,
    enabled: Boolean = true, whole: Boolean = false, error: String? = null,
) {
    RmTextField(
        value, onValue, label, modifier, error = error, enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = if (whole) KeyboardType.Number else KeyboardType.Decimal),
    )
}

@Composable
internal fun tierLabel(number: Int, lower: Double, upper: Double?, unit: String): String {
    return when {
        upper == null -> stringResource(R.string.utility_band_above, number, displayQuantity(lower), unit)
        lower % 1 == 0.0 && upper % 1 == 0.0 ->
            stringResource(R.string.utility_band_range, number, displayQuantity(lower + 1), displayQuantity(upper), unit)
        else -> stringResource(R.string.utility_band_above_to, number, displayQuantity(lower), displayQuantity(upper), unit)
    }
}
