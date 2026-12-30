package com.group6.roommate.feature.inventory

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.group6.roommate.R
import com.group6.roommate.feature.chat.chatCaptureDirectory
import com.group6.roommate.feature.chat.chatCaptureUri
import com.group6.roommate.feature.room.RoomMember
import com.group6.roommate.feature.shopping.parsePositiveQuantity
import com.group6.roommate.feature.shopping.sanitizeQuantityInput
import com.group6.roommate.ui.components.MemberAvatar
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.components.resolveAvatarUrl
import com.group6.roommate.ui.theme.RoomMateTheme
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

private val RoomZone: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")
private val MovementTimeFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(RoomZone)

private fun formatMovementTime(iso: String): String = try {
    MovementTimeFormatter.format(Instant.parse(iso))
} catch (_: DateTimeParseException) {
    iso
}

private fun pickerUtcDate(millis: Long): LocalDate =
    Instant.ofEpochMilli(millis).atOffset(ZoneOffset.UTC).toLocalDate()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConsumableFormSheet(
    editing: InventoryItem?,
    busy: Boolean,
    error: InventoryNotice?,
    onDismiss: () -> Unit,
    onCreate: (name: String, unit: String, quantity: Double, minQuantity: Double, capacity: Double?) -> Unit,
    onUpdate: (id: String, name: String, unit: String, minQuantity: Double, capacity: PatchField<Double>) -> Unit,
) {
    val key = editing?.id ?: "new-consumable"
    var name by rememberSaveable(key) { mutableStateOf(editing?.name.orEmpty()) }
    var unit by rememberSaveable(key) { mutableStateOf(editing?.unit.orEmpty()) }
    var quantityText by rememberSaveable(key) { mutableStateOf("") }
    var minQuantityText by rememberSaveable(key) {
        mutableStateOf(editing?.let { formatQuantity(it.minQuantity) } ?: "0")
    }
    var capacityText by rememberSaveable(key) {
        mutableStateOf(editing?.capacity?.let(::formatQuantity).orEmpty())
    }

    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scheme = MaterialTheme.colorScheme
    val isEdit = editing != null

    val parsedQuantity = if (isEdit) 0.0 else parseNonNegativeQuantity(quantityText)
    val parsedMin = parseNonNegativeQuantity(minQuantityText)
    val trimmedCapacity = capacityText.trim()
    val parsedCapacity = if (trimmedCapacity.isEmpty()) null else parsePositiveQuantity(trimmedCapacity)
    val capacityValid = trimmedCapacity.isEmpty() || parsedCapacity != null
    val canSave = name.trim().isNotEmpty() &&
        unit.trim().isNotEmpty() &&
        parsedQuantity != null &&
        parsedMin != null &&
        capacityValid &&
        !busy

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = sheet,
        containerColor = scheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .imePadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(
                    if (isEdit) R.string.inventory_edit_consumable else R.string.inventory_add_consumable,
                ),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            RmTextField(
                value = name,
                // Ignore typing while busy rather than disabling, matching ShoppingSheets IME handling.
                onValueChange = { if (!busy && it.length <= 120) name = it },
                label = stringResource(R.string.inventory_field_name),
                placeholder = stringResource(R.string.inventory_field_name_hint),
                containerColor = scheme.surface,
            )
            RmTextField(
                value = unit,
                onValueChange = { if (!busy && it.length <= 40) unit = it },
                label = stringResource(R.string.inventory_field_unit),
                placeholder = stringResource(R.string.inventory_field_unit_hint),
                containerColor = scheme.surface,
            )
            if (!isEdit) {
                RmTextField(
                    value = quantityText,
                    onValueChange = { if (!busy) quantityText = sanitizeQuantityInput(it) },
                    label = stringResource(R.string.inventory_field_quantity),
                    placeholder = "0",
                    containerColor = scheme.surface,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            }
            RmTextField(
                value = minQuantityText,
                onValueChange = { if (!busy) minQuantityText = sanitizeQuantityInput(it) },
                label = stringResource(R.string.inventory_field_min_quantity),
                placeholder = "0",
                containerColor = scheme.surface,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            RmTextField(
                value = capacityText,
                onValueChange = { if (!busy) capacityText = sanitizeQuantityInput(it) },
                label = stringResource(R.string.inventory_field_capacity),
                containerColor = scheme.surface,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            error?.let { SheetErrorText(it) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RmButton(
                    text = stringResource(R.string.inventory_cancel),
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    variant = RmButtonVariant.Text,
                    enabled = !busy,
                )
                RmButton(
                    text = stringResource(R.string.inventory_save),
                    onClick = {
                        val min = parsedMin ?: return@RmButton
                        if (editing == null) {
                            val qty = parsedQuantity ?: return@RmButton
                            onCreate(name, unit, qty, min, parsedCapacity)
                        } else {
                            val capPatch = when {
                                trimmedCapacity.isEmpty() && editing.capacity != null -> PatchField.Clear
                                trimmedCapacity.isEmpty() -> PatchField.Unchanged
                                parsedCapacity != null -> PatchField.Set(parsedCapacity)
                                else -> return@RmButton
                            }
                            onUpdate(editing.id, name, unit, min, capPatch)
                        }
                    },
                    modifier = Modifier.weight(1f),
                    enabled = canSave,
                    loading = busy,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StockMovementSheet(
    item: InventoryItem,
    mode: MovementMode,
    busy: Boolean,
    error: InventoryNotice?,
    onDismiss: () -> Unit,
    onSubmit: (amount: Double, note: String?) -> Unit,
) {
    var amountText by rememberSaveable(item.id, mode.name) { mutableStateOf("") }
    var noteText by rememberSaveable(item.id, mode.name) { mutableStateOf("") }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scheme = MaterialTheme.colorScheme
    val parsedAmount = parsePositiveQuantity(amountText)
    val canSubmit = parsedAmount != null && !busy

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = sheet,
        containerColor = scheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .imePadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(
                        if (mode == MovementMode.USE) {
                            R.string.inventory_movement_use_title
                        } else {
                            R.string.inventory_movement_restock_title
                        },
                        item.name,
                    ),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = stringResource(
                        R.string.inventory_current_stock,
                        formatQuantity(item.quantity),
                        item.unit,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = RoomMateTheme.colors.textSecondary,
                )
            }
            RmTextField(
                value = amountText,
                onValueChange = { if (!busy) amountText = sanitizeQuantityInput(it) },
                label = stringResource(R.string.inventory_movement_amount_label, item.unit),
                placeholder = "1",
                containerColor = scheme.surface,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            RmTextField(
                value = noteText,
                onValueChange = { if (!busy && it.length <= 200) noteText = it },
                label = stringResource(R.string.inventory_movement_note_label),
                containerColor = scheme.surface,
            )
            error?.let { SheetErrorText(it) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RmButton(
                    text = stringResource(R.string.inventory_cancel),
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    variant = RmButtonVariant.Text,
                    enabled = !busy,
                )
                RmButton(
                    text = stringResource(
                        if (mode == MovementMode.USE) {
                            R.string.inventory_action_use
                        } else {
                            R.string.inventory_action_restock
                        },
                    ),
                    onClick = { parsedAmount?.let { onSubmit(it, noteText) } },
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
internal fun MovementHistorySheet(
    item: InventoryItem,
    movements: List<StockMovement>,
    hasMore: Boolean,
    loading: Boolean,
    loadingMore: Boolean,
    failed: Boolean,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val softAlpha = if (colors.isDark) 0.22f else 0.12f

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheet,
        containerColor = scheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.75f)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.inventory_movement_history_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
            }

            when {
                loading -> Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.dp) }
                failed -> InventoryErrorCard(
                    message = stringResource(R.string.inventory_movement_load_failed),
                    onRetry = onRetry,
                )
                movements.isEmpty() -> Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.inventory_movement_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(movements, key = StockMovement::id) { mv ->
                        val positive = mv.delta > 0.0
                        val deltaColor = if (positive) colors.success else scheme.error
                        val deltaPrefix = if (positive) "+" else "-"
                        val deltaText = "$deltaPrefix${formatQuantity(kotlin.math.abs(mv.delta))} ${item.unit}"
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = scheme.surface,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                MemberAvatar(name = mv.member.name, avatarUrl = mv.member.avatarUrl, size = 34.dp)
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = mv.member.name,
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontWeight = FontWeight.SemiBold,
                                            ),
                                            color = scheme.onSurface,
                                        )
                                        Text(
                                            text = deltaText,
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontWeight = FontWeight.Bold,
                                            ),
                                            color = deltaColor,
                                        )
                                    }
                                    if (!mv.note.isNullOrBlank()) {
                                        Text(
                                            text = mv.note,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = scheme.onSurface,
                                        )
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            text = formatMovementTime(mv.createdAt),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textSecondary,
                                        )
                                        if (mv.shoppingItemId != null) {
                                            Box(
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(scheme.primary.copy(alpha = softAlpha))
                                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                                            ) {
                                                Text(
                                                    text = stringResource(R.string.inventory_movement_from_shopping),
                                                    style = MaterialTheme.typography.labelSmall.copy(
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                    ),
                                                    color = scheme.primary,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (hasMore) {
                        item(key = "movements-load-more") {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (loadingMore) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(22.dp),
                                        strokeWidth = 2.dp,
                                    )
                                } else {
                                    TextButton(onClick = onLoadMore) {
                                        Text(
                                            text = stringResource(R.string.inventory_load_more),
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AssetFormSheet(
    editing: AssetItem?,
    members: List<RoomMember>,
    myMemberId: String,
    busy: Boolean,
    error: InventoryNotice?,
    onDismiss: () -> Unit,
    onCreate: (
        name: String,
        ownerMemberId: String?,
        location: String?,
        condition: AssetCondition,
        photoUri: String?,
    ) -> Unit,
    onUpdate: (
        id: String,
        name: String,
        ownerMemberId: PatchField<String>,
        location: PatchField<String>,
        condition: AssetCondition,
        photoUri: String?,
        removePhoto: Boolean,
    ) -> Unit,
) {
    val context = LocalContext.current
    val key = editing?.id ?: "new-asset"
    var name by rememberSaveable(key) { mutableStateOf(editing?.name.orEmpty()) }
    var ownerMemberId by rememberSaveable(key) { mutableStateOf(editing?.owner?.id) }
    var location by rememberSaveable(key) { mutableStateOf(editing?.location.orEmpty()) }
    var conditionName by rememberSaveable(key) {
        mutableStateOf((editing?.condition ?: AssetCondition.GOOD).name)
    }
    var newPhotoUri by rememberSaveable(key) { mutableStateOf<String?>(null) }
    var removePhoto by rememberSaveable(key) { mutableStateOf(false) }
    var captureFileName by rememberSaveable(key) { mutableStateOf<String?>(null) }
    var cameraUnavailable by rememberSaveable(key) { mutableStateOf(false) }

    val condition = AssetCondition.entries.find { it.name == conditionName } ?: AssetCondition.GOOD

    val pickPhoto = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            newPhotoUri = uri.toString()
            removePhoto = false
            cameraUnavailable = false
        }
    }

    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val capture = captureFileName?.let { File(chatCaptureDirectory(context), it) }
        captureFileName = null
        if (capture != null) {
            if (ok) {
                newPhotoUri = chatCaptureUri(context, capture).toString()
                removePhoto = false
                cameraUnavailable = false
            } else {
                capture.delete()
            }
        }
    }

    fun launchCamera() {
        try {
            val dir = chatCaptureDirectory(context).apply { mkdirs() }
            val file = File.createTempFile("asset-", ".jpg", dir)
            captureFileName = file.name
            cameraUnavailable = false
            takePhoto.launch(chatCaptureUri(context, file))
        } catch (_: ActivityNotFoundException) {
            captureFileName?.let { File(chatCaptureDirectory(context), it).delete() }
            captureFileName = null
            cameraUnavailable = true
        } catch (_: IOException) {
            captureFileName = null
            cameraUnavailable = true
        }
    }

    val existingPhotoUrl = if (!removePhoto) resolveAvatarUrl(editing?.photoUrl) else null
    val hasPhoto = newPhotoUri != null || existingPhotoUrl != null
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val canSave = name.trim().isNotEmpty() && !busy

    val ownerChoices = remember(members, editing) {
        val list = members.map { it.id to it.displayName }.toMutableList()
        editing?.owner?.let { current ->
            if (list.none { it.first == current.id }) {
                list += current.id to current.name
            }
        }
        list
    }

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = sheet,
        containerColor = scheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .imePadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(if (editing == null) R.string.asset_add_title else R.string.asset_edit_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            RmTextField(
                value = name,
                onValueChange = { if (!busy && it.length <= 120) name = it },
                label = stringResource(R.string.asset_field_name),
                placeholder = stringResource(R.string.asset_field_name_hint),
                containerColor = scheme.surface,
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.asset_field_owner),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = ownerMemberId == null,
                        onClick = { if (!busy) ownerMemberId = null },
                        label = { Text(stringResource(R.string.asset_owner_shared)) },
                    )
                    ownerChoices.forEach { (memberId, displayName) ->
                        val label = if (myMemberId.isNotEmpty() && memberId == myMemberId) {
                            stringResource(R.string.asset_owner_you)
                        } else {
                            displayName
                        }
                        FilterChip(
                            selected = ownerMemberId == memberId,
                            onClick = { if (!busy) ownerMemberId = memberId },
                            label = { Text(label) },
                        )
                    }
                }
            }

            RmTextField(
                value = location,
                onValueChange = { if (!busy && it.length <= 120) location = it },
                label = stringResource(R.string.asset_field_location),
                placeholder = stringResource(R.string.asset_field_location_hint),
                containerColor = scheme.surface,
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.asset_condition_action),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AssetCondition.entries.forEach { option ->
                        FilterChip(
                            selected = condition == option,
                            onClick = { if (!busy) conditionName = option.name },
                            label = { Text(stringResource(assetConditionLabelRes(option))) },
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.asset_field_photo),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RmButton(
                        text = stringResource(R.string.asset_take_photo),
                        onClick = ::launchCamera,
                        modifier = Modifier.weight(1f),
                        variant = RmButtonVariant.Secondary,
                        enabled = !busy,
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_camera),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                    )
                    RmButton(
                        text = stringResource(R.string.asset_pick_photo),
                        onClick = {
                            pickPhoto.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                        modifier = Modifier.weight(1f),
                        variant = RmButtonVariant.Secondary,
                        enabled = !busy,
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_image),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                    )
                }
                if (cameraUnavailable) {
                    Text(
                        text = stringResource(R.string.inventory_error_camera_unavailable),
                        color = scheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (hasPhoto) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(76.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(colors.controlFill),
                        ) {
                            val localUri = newPhotoUri
                            if (localUri != null) {
                                AsyncImage(
                                    model = localUri.toUri(),
                                    contentDescription = name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else if (existingPhotoUrl != null) {
                                val fileId = editing?.photoFileId
                                AsyncImage(
                                    model = remember(existingPhotoUrl, fileId) {
                                        ImageRequest.Builder(context)
                                            .data(existingPhotoUrl)
                                            .apply {
                                                if (fileId != null) {
                                                    memoryCacheKey(fileId)
                                                    diskCacheKey(fileId)
                                                }
                                            }
                                            .build()
                                    },
                                    contentDescription = name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                        TextButton(
                            onClick = {
                                newPhotoUri = null
                                removePhoto = true
                            },
                            enabled = !busy,
                        ) {
                            Text(
                                text = stringResource(R.string.asset_remove_photo),
                                color = scheme.error,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            error?.let { SheetErrorText(it) }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RmButton(
                    text = stringResource(R.string.inventory_cancel),
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    variant = RmButtonVariant.Text,
                    enabled = !busy,
                )
                RmButton(
                    text = stringResource(R.string.inventory_save),
                    onClick = {
                        if (editing == null) {
                            onCreate(name, ownerMemberId, location, condition, newPhotoUri)
                        } else {
                            val nextOwner = ownerMemberId
                            val ownerPatch = when {
                                nextOwner == editing.owner?.id -> PatchField.Unchanged
                                nextOwner == null -> PatchField.Clear
                                else -> PatchField.Set(nextOwner)
                            }
                            val trimmedLocation = location.trim()
                            val locationPatch = when {
                                trimmedLocation == editing.location.orEmpty() -> PatchField.Unchanged
                                trimmedLocation.isEmpty() -> PatchField.Clear
                                else -> PatchField.Set(trimmedLocation)
                            }
                            onUpdate(
                                editing.id,
                                name,
                                ownerPatch,
                                locationPatch,
                                condition,
                                newPhotoUri,
                                removePhoto && newPhotoUri == null,
                            )
                        }
                    },
                    modifier = Modifier.weight(1f),
                    enabled = canSave,
                    loading = busy,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AssetConditionSheet(
    asset: AssetItem,
    busy: Boolean,
    error: InventoryNotice?,
    onDismiss: () -> Unit,
    onSave: (AssetCondition) -> Unit,
) {
    var selectedName by rememberSaveable(asset.id) { mutableStateOf(asset.condition.name) }
    val selected = AssetCondition.entries.find { it.name == selectedName } ?: asset.condition
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = sheet,
        containerColor = scheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.asset_condition_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = asset.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
            }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = scheme.surface,
            ) {
                Column {
                    AssetCondition.entries.forEachIndexed { index, option ->
                        val isSelected = selected == option
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !busy) { selectedName = option.name }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            AssetConditionChip(option)
                            if (isSelected) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_check),
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = scheme.primary,
                                )
                            }
                        }
                        if (index < AssetCondition.entries.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 16.dp),
                                color = colors.separator,
                                thickness = 0.5.dp,
                            )
                        }
                    }
                }
            }
            error?.let { SheetErrorText(it) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RmButton(
                    text = stringResource(R.string.inventory_cancel),
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    variant = RmButtonVariant.Text,
                    enabled = !busy,
                )
                RmButton(
                    text = stringResource(R.string.inventory_save),
                    onClick = { onSave(selected) },
                    modifier = Modifier.weight(1f),
                    enabled = !busy,
                    loading = busy,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BorrowAssetSheet(
    asset: AssetItem,
    myMemberId: String,
    busy: Boolean,
    error: InventoryNotice?,
    onDismiss: () -> Unit,
    onConfirm: (dueOn: String) -> Unit,
) {
    val today = remember { LocalDate.now(RoomZone) }
    var selectedDateIso by rememberSaveable(asset.id) { mutableStateOf(today.plusDays(1).toString()) }
    var showDatePicker by rememberSaveable(asset.id) { mutableStateOf(false) }

    val selectedDate = try {
        LocalDate.parse(selectedDateIso)
    } catch (_: DateTimeParseException) {
        today.plusDays(1)
    }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = sheet,
        containerColor = scheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.asset_borrow_title, asset.name),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = assetOwnerLabel(asset.owner, myMemberId),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
            }

            Surface(
                onClick = { if (!busy) showDatePicker = true },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = scheme.surface,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.asset_borrow_due_label),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                        Text(
                            text = formatDueDate(selectedDate.toString()),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = scheme.onSurface,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_calendar),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = scheme.primary,
                        )
                        Text(
                            text = stringResource(R.string.asset_borrow_pick_date),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = scheme.primary,
                        )
                    }
                }
            }

            error?.let { SheetErrorText(it) }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RmButton(
                    text = stringResource(R.string.inventory_cancel),
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    variant = RmButtonVariant.Text,
                    enabled = !busy,
                )
                RmButton(
                    text = stringResource(R.string.asset_action_borrow),
                    onClick = { onConfirm(selectedDate.toString()) },
                    modifier = Modifier.weight(1f),
                    enabled = !busy && !selectedDate.isBefore(today),
                    loading = busy,
                )
            }
        }
    }

    if (showDatePicker) {
        val initialMillis = selectedDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = initialMillis,
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean =
                    !pickerUtcDate(utcTimeMillis).isBefore(today)

                override fun isSelectableYear(year: Int): Boolean = year >= today.year
            },
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { millis ->
                            selectedDateIso = pickerUtcDate(millis).toString()
                        }
                        showDatePicker = false
                    },
                    enabled = pickerState.selectedDateMillis != null,
                ) {
                    Text(stringResource(R.string.inventory_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text(stringResource(R.string.inventory_cancel))
                }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }
}

@Composable
internal fun DeleteConfirmDialog(
    title: String,
    message: String,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(title) },
        text = { Text(message) },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) {
                Text(stringResource(R.string.inventory_cancel))
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !busy) {
                Text(
                    text = stringResource(R.string.inventory_delete),
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
    )
}

@Composable
private fun SheetErrorText(notice: InventoryNotice) {
    Text(
        text = stringResource(notice.message),
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
        fontWeight = FontWeight.Medium,
    )
}
