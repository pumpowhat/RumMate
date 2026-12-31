package com.group6.roommate.feature.shopping

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.group6.roommate.R
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.feature.expense.ExpenseErrorText
import com.group6.roommate.feature.expense.UiText
import com.group6.roommate.feature.inventory.formatQuantity
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.theme.RoomMateTheme
import java.math.BigDecimal

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddShoppingItemSheet(
    busy: Boolean,
    error: ShoppingNotice?,
    onDismiss: () -> Unit,
    onAdd: (String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scheme = MaterialTheme.colorScheme
    val canSubmit = name.trim().isNotEmpty() && !busy

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = sheet,
        containerColor = scheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                stringResource(R.string.shopping_add_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            RmTextField(
                value = name,
                // Ignore typing while busy instead of disabling the field: on Android 9 losing focus that way
                // closes the keyboard but leaves the sheet stuck above it.
                onValueChange = { if (!busy && it.length <= 120) name = it },
                label = stringResource(R.string.shopping_name_label),
                placeholder = stringResource(R.string.shopping_name_hint),
                containerColor = scheme.surface,
            )
            error?.let { ExpenseErrorText(UiText(it.message)) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RmButton(
                    text = stringResource(R.string.room_cancel),
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    variant = RmButtonVariant.Text,
                    enabled = !busy,
                )
                RmButton(
                    text = stringResource(R.string.shopping_add_action),
                    onClick = { onAdd(name) },
                    modifier = Modifier.weight(1f),
                    enabled = canSubmit,
                    loading = busy,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MarkBoughtSheet(
    item: ShoppingItem,
    busy: Boolean,
    error: ShoppingNotice?,
    onDismiss: () -> Unit,
    onConfirm: (Long, Double?) -> Unit,
) {
    var priceText by rememberSaveable(item.id) { mutableStateOf("") }
    var quantityText by rememberSaveable(item.id) { mutableStateOf("") }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val activeInventory = item.inventory?.takeIf { item.origin == ShoppingOrigin.LOW_STOCK && !it.archived }
    val needsQuantity = item.origin == ShoppingOrigin.LOW_STOCK && item.inventory?.archived != true
    val parsedPrice = priceText.toLongOrNull()
    val parsedQuantity = if (needsQuantity) parsePositiveQuantity(quantityText) else null
    val canSubmit = parsedPrice != null && parsedPrice >= 0L &&
        (!needsQuantity || parsedQuantity != null) && !busy

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = sheet,
        containerColor = scheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(R.string.shopping_bought_sheet_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    item.name,
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (needsQuantity) {
                RmTextField(
                    value = quantityText,
                    onValueChange = { value -> if (!busy) quantityText = sanitizeQuantityInput(value) },
                    label = activeInventory?.let {
                        stringResource(R.string.shopping_quantity_label_unit, it.unit)
                    } ?: stringResource(R.string.shopping_quantity_label),
                    placeholder = stringResource(R.string.shopping_quantity_hint),
                    containerColor = scheme.surface,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                val capacity = activeInventory?.capacity
                if (activeInventory != null && capacity != null && capacity > activeInventory.quantity) {
                    val refill = formatQuantity(
                        (BigDecimal.valueOf(capacity) - BigDecimal.valueOf(activeInventory.quantity)).toDouble(),
                    )
                    Text(
                        stringResource(R.string.shopping_refill_hint, refill, activeInventory.unit),
                        color = colors.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            RmTextField(
                value = priceText,
                onValueChange = { value -> if (!busy) priceText = value.filter(Char::isDigit).take(12) },
                label = stringResource(R.string.shopping_price_label),
                placeholder = stringResource(R.string.shopping_price_hint),
                containerColor = scheme.surface,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            if (parsedPrice != null) {
                Text(
                    text = formatVnd(parsedPrice),
                    color = scheme.primary,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                stringResource(R.string.shopping_zero_price_note),
                color = colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
            error?.let { ExpenseErrorText(UiText(it.message)) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RmButton(
                    text = stringResource(R.string.room_cancel),
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    variant = RmButtonVariant.Text,
                    enabled = !busy,
                )
                RmButton(
                    text = stringResource(R.string.shopping_bought_action),
                    onClick = {
                        if (parsedPrice != null && (!needsQuantity || parsedQuantity != null)) {
                            onConfirm(parsedPrice, if (needsQuantity) parsedQuantity else null)
                        }
                    },
                    modifier = Modifier.weight(1f),
                    enabled = canSubmit,
                    loading = busy,
                )
            }
        }
    }
}

private val MaxInventoryQuantity = BigDecimal("999999999.999")

internal fun sanitizeQuantityInput(raw: String): String {
    val normalized = raw.replace(',', '.')
    val out = StringBuilder()
    var seenDot = false
    var integerDigits = 0
    var fractionDigits = 0
    for (ch in normalized) {
        when {
            ch == '.' && !seenDot -> {
                seenDot = true
                out.append(ch)
            }
            ch.isDigit() -> {
                if (seenDot) {
                    if (fractionDigits < 3) {
                        out.append(ch)
                        fractionDigits++
                    }
                } else if (integerDigits < 9) {
                    out.append(ch)
                    integerDigits++
                }
            }
        }
    }
    return out.toString()
}

internal fun parsePositiveQuantity(raw: String): Double? {
    val normalized = raw.trim().replace(',', '.')
    if (normalized.isEmpty() || normalized == ".") return null
    val decimal = normalized.toBigDecimalOrNull() ?: return null
    if (decimal.compareTo(BigDecimal.ZERO) <= 0 || decimal > MaxInventoryQuantity || decimal.scale() > 3) {
        return null
    }
    return decimal.toDouble().takeIf { it.isFinite() && it > 0.0 }
}

@Composable
internal fun DeleteShoppingItemDialog(
    item: ShoppingItem,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.shopping_delete_title)) },
        text = { Text(stringResource(R.string.shopping_delete_message, item.name)) },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) {
                Text(stringResource(R.string.room_cancel))
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !busy) {
                Text(
                    stringResource(R.string.shopping_delete),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
    )
}
