package com.group6.roommate.feature.utility

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.group6.roommate.R
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.theme.ButtonBlue
import com.group6.roommate.ui.theme.RoomMateTheme
import java.time.LocalDate

@Composable
internal fun UtilityMonthControl(
    value: LocalDate, label: String, enabled: Boolean, onChange: (LocalDate) -> Unit,
) {
    var picking by rememberSaveable { mutableStateOf(false) }
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium)
        RmButton(monthLabel(value.toString()), { picking = true }, variant = RmButtonVariant.Secondary, enabled = enabled)
    }
    if (picking) {
        var year by rememberSaveable(value.year) { mutableIntStateOf(value.year) }
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text(label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = { year-- }, enabled = year > 1900) {
                            Text(stringResource(R.string.utility_previous_year))
                        }
                        Text(year.toString(), style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = { year++ }, enabled = year < 2100) {
                            Text(stringResource(R.string.utility_next_year))
                        }
                    }
                    (1..12).chunked(3).forEach { months ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            months.forEach { month ->
                                val isSelected = year == value.year && month == value.monthValue
                                Surface(
                                    onClick = {
                                        onChange(LocalDate.of(year, month, 1))
                                        picking = false
                                    },
                                    modifier = Modifier.weight(1f).semantics {
                                        this.role = Role.RadioButton
                                        this.selected = isSelected
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (isSelected) ButtonBlue else RoomMateTheme.colors.controlFill,
                                ) {
                                    Text(
                                        stringResource(R.string.utility_month_option, month),
                                        modifier = Modifier.padding(vertical = 9.dp),
                                        color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurface,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { picking = false }) { Text(stringResource(R.string.utility_cancel)) }
            },
        )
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
