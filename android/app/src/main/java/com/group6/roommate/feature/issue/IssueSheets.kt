package com.group6.roommate.feature.issue

import android.content.ActivityNotFoundException
import android.content.ContentResolver
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.group6.roommate.R
import com.group6.roommate.feature.chat.chatCaptureDirectory
import com.group6.roommate.feature.chat.chatCaptureUri
import com.group6.roommate.feature.expense.ExpenseRoomMember
import com.group6.roommate.feature.expense.ExpenseRoster
import com.group6.roommate.feature.expense.SplitEditorSection
import com.group6.roommate.feature.expense.SplitMode
import com.group6.roommate.feature.expense.expenseMemberName
import com.group6.roommate.feature.expense.vndOrNull
import com.group6.roommate.feature.stay.RoomZone
import com.group6.roommate.ui.components.MemberAvatar
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.theme.RoomMateTheme
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.ZonedDateTime

private const val MaxUpdatePhotos = 10

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AssignPlanSheet(
    detail: IssueDetail,
    members: List<ExpenseRoomMember>,
    myMemberId: String?,
    busy: Boolean,
    errorRes: Int?,
    onDismiss: () -> Unit,
    onSave: (assigneeMemberId: String?, scheduledRepairAt: String?, estimatedCost: Long?) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedAssignee by rememberSaveable(detail.id) { mutableStateOf(detail.assignee?.memberId) }
    var estimateText by rememberSaveable(detail.id) {
        mutableStateOf(detail.estimatedCost?.toString().orEmpty())
    }
    val initialZoned = remember(detail.scheduledRepairAt) {
        detail.scheduledRepairAt?.let {
            runCatching { Instant.parse(it).atZone(RoomZone) }.getOrNull()
        }
    }
    var scheduledDate by rememberSaveable(detail.id) { mutableStateOf(initialZoned?.toLocalDate()) }
    var scheduledTime by rememberSaveable(detail.id) {
        mutableStateOf(initialZoned?.toLocalTime() ?: LocalTime.of(14, 0))
    }
    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 580.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.issue_assign_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )

            Text(
                text = stringResource(R.string.issue_field_assignee),
                color = RoomMateTheme.colors.textSecondary,
                style = MaterialTheme.typography.labelLarge,
            )
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = RoomMateTheme.colors.input,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !busy) { selectedAssignee = null }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        RadioButton(
                            selected = selectedAssignee == null,
                            onClick = { if (!busy) selectedAssignee = null },
                        )
                        Text(stringResource(R.string.issue_unassigned), fontSize = 14.sp)
                    }
                    members.forEach { member ->
                        HorizontalDivider(color = RoomMateTheme.colors.separator, thickness = 0.5.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !busy) { selectedAssignee = member.id }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            RadioButton(
                                selected = selectedAssignee == member.id,
                                onClick = { if (!busy) selectedAssignee = member.id },
                            )
                            MemberAvatar(name = member.displayName, size = 28.dp)
                            Text(expenseMemberName(myMemberId, member), fontSize = 14.sp)
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.issue_field_schedule),
                    color = RoomMateTheme.colors.textSecondary,
                    style = MaterialTheme.typography.labelLarge,
                )
                val previewIso = scheduledDate?.let { d ->
                    ZonedDateTime.of(d, scheduledTime, RoomZone).toInstant().toString()
                }
                Text(
                    text = previewIso?.let(::formatIssueSchedule) ?: stringResource(R.string.issue_no_schedule),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (previewIso != null) FontWeight.Medium else FontWeight.Normal,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RmButton(
                        text = stringResource(R.string.issue_assign_pick_date),
                        onClick = { showDatePicker = true },
                        modifier = Modifier.weight(1f),
                        variant = RmButtonVariant.Secondary,
                        enabled = !busy,
                    )
                    RmButton(
                        text = stringResource(R.string.issue_assign_pick_time),
                        onClick = {
                            if (scheduledDate == null) scheduledDate = LocalDate.now(RoomZone)
                            showTimePicker = true
                        },
                        modifier = Modifier.weight(1f),
                        variant = RmButtonVariant.Secondary,
                        enabled = !busy,
                    )
                }
                if (scheduledDate != null) {
                    TextButton(
                        onClick = { scheduledDate = null },
                        enabled = !busy,
                    ) {
                        Text(stringResource(R.string.issue_assign_clear_schedule))
                    }
                }
            }

            RmTextField(
                value = estimateText,
                onValueChange = { estimateText = it.filter { ch -> ch.isDigit() }.take(13) },
                label = stringResource(R.string.issue_assign_estimate_label),
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )

            errorRes?.let { err ->
                Text(
                    text = stringResource(err),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            RmButton(
                text = stringResource(R.string.issue_assign_save),
                onClick = {
                    val scheduleIso = scheduledDate?.let { date ->
                        ZonedDateTime.of(date, scheduledTime, RoomZone).toInstant().toString()
                    }
                    val cost = estimateText.trim().takeIf { it.isNotEmpty() }?.vndOrNull()
                    onSave(selectedAssignee, scheduleIso, cost)
                },
                modifier = Modifier.fillMaxWidth(),
                loading = busy,
            )
            Spacer(Modifier.height(16.dp))
        }
    }

    if (showDatePicker) {
        val initialMillis = (scheduledDate ?: LocalDate.now(RoomZone))
            .atStartOfDay(ZoneOffset.UTC)
            .toInstant()
            .toEpochMilli()
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { millis ->
                            scheduledDate = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                        }
                        showDatePicker = false
                    },
                ) { Text(stringResource(R.string.issue_assign_save)) }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text(stringResource(R.string.issue_cancel))
                }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }

    if (showTimePicker) {
        val timeState = rememberTimePickerState(
            initialHour = scheduledTime.hour,
            initialMinute = scheduledTime.minute,
            is24Hour = true,
        )
        AlertDialog(
            onDismissRequest = { showTimePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        scheduledTime = LocalTime.of(timeState.hour, timeState.minute)
                        showTimePicker = false
                    },
                ) { Text(stringResource(R.string.issue_assign_save)) }
            },
            dismissButton = {
                TextButton(onClick = { showTimePicker = false }) {
                    Text(stringResource(R.string.issue_cancel))
                }
            },
            text = { TimePicker(state = timeState) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddIssueUpdateSheet(
    currentStatus: IssueStatus,
    busy: Boolean,
    errorRes: Int?,
    onDismiss: () -> Unit,
    onSubmit: (body: String, nextStatus: IssueStatus?, photoUris: List<String>, resolver: ContentResolver) -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var note by rememberSaveable { mutableStateOf("") }
    var nextStatus by rememberSaveable { mutableStateOf<IssueStatus?>(null) }
    var photoUris by rememberSaveable { mutableStateOf(listOf<String>()) }
    var captureFileName by rememberSaveable { mutableStateOf<String?>(null) }
    var cameraUnavailable by rememberSaveable { mutableStateOf(false) }

    val pickPhotos = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MaxUpdatePhotos),
    ) { uris ->
        if (uris.isNotEmpty()) {
            photoUris = (photoUris + uris.map { it.toString() }).distinct().take(MaxUpdatePhotos)
            cameraUnavailable = false
        }
    }

    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val capture = captureFileName?.let { File(chatCaptureDirectory(context), it) }
        captureFileName = null
        if (capture != null) {
            if (ok) {
                photoUris = (photoUris + chatCaptureUri(context, capture).toString()).distinct().take(MaxUpdatePhotos)
                cameraUnavailable = false
            } else {
                capture.delete()
            }
        }
    }

    fun launchCamera() {
        try {
            val dir = chatCaptureDirectory(context).apply { mkdirs() }
            val file = File.createTempFile("issue-upd-", ".jpg", dir)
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

    val nextOptions = allowedNextStatuses(currentStatus)
    val canSubmit = canSubmitIssueUpdate(note, nextStatus, photoUris.size) && !busy
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val softAlpha = if (colors.isDark) 0.22f else 0.12f

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.issue_update_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )

            RmTextField(
                value = note,
                onValueChange = { note = it.take(MAX_ISSUE_TEXT) },
                label = stringResource(R.string.issue_update_note_label),
                modifier = Modifier.fillMaxWidth(),
                placeholder = stringResource(R.string.issue_update_note_placeholder),
                singleLine = false,
                enabled = !busy,
            )

            if (nextOptions.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.issue_update_status_label),
                        color = colors.textSecondary,
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val keepSelected = nextStatus == null
                        Surface(
                            onClick = { if (!busy) nextStatus = null },
                            shape = CircleShape,
                            color = if (keepSelected) scheme.primary.copy(alpha = softAlpha) else colors.controlFill,
                        ) {
                            Text(
                                text = stringResource(R.string.issue_update_status_keep),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                color = if (keepSelected) scheme.primary else colors.textSecondary,
                                fontSize = 13.sp,
                                fontWeight = if (keepSelected) FontWeight.SemiBold else FontWeight.Medium,
                            )
                        }
                        nextOptions.forEach { option ->
                            val isSelected = nextStatus == option
                            Surface(
                                onClick = { if (!busy) nextStatus = option },
                                shape = CircleShape,
                                color = if (isSelected) scheme.primary.copy(alpha = softAlpha) else colors.controlFill,
                            ) {
                                Text(
                                    text = stringResource(issueStatusLabel(option)),
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    color = if (isSelected) scheme.primary else colors.textSecondary,
                                    fontSize = 13.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RmButton(
                    text = stringResource(R.string.issue_form_take_photo),
                    onClick = ::launchCamera,
                    modifier = Modifier.weight(1f),
                    variant = RmButtonVariant.Secondary,
                    enabled = !busy && photoUris.size < MaxUpdatePhotos,
                    leadingIcon = {
                        Icon(painterResource(R.drawable.ic_camera), contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                )
                RmButton(
                    text = stringResource(R.string.issue_form_pick_photo),
                    onClick = {
                        pickPhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    modifier = Modifier.weight(1f),
                    variant = RmButtonVariant.Secondary,
                    enabled = !busy && photoUris.size < MaxUpdatePhotos,
                    leadingIcon = {
                        Icon(painterResource(R.drawable.ic_image), contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                )
            }

            if (cameraUnavailable) {
                Text(
                    text = stringResource(R.string.issue_camera_unavailable),
                    color = scheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            if (photoUris.isNotEmpty()) {
                SelectedPhotoStrip(
                    uris = photoUris,
                    enabled = !busy,
                    onRemove = { uri -> photoUris = photoUris.filterNot { it == uri } },
                )
            }

            errorRes?.let { err ->
                Text(
                    text = stringResource(err),
                    color = scheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            RmButton(
                text = stringResource(R.string.issue_update_submit),
                onClick = { onSubmit(note, nextStatus, photoUris, context.contentResolver) },
                modifier = Modifier.fillMaxWidth(),
                enabled = canSubmit,
                loading = busy,
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecordIssueExpenseSheet(
    roster: ExpenseRoster?,
    form: IssueExpenseFormState,
    busy: Boolean,
    errorRes: Int?,
    onDismiss: () -> Unit,
    onAmountChange: (String) -> Unit,
    onSelectPayer: (String) -> Unit,
    onMode: (SplitMode) -> Unit,
    onToggleMember: (String) -> Unit,
    onPercent: (String, String) -> Unit,
    onFixed: (String, String) -> Unit,
    onStep: (String, Boolean) -> Unit,
    onShiftMonth: (Long) -> Unit,
    onSubmit: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val members = roster?.members.orEmpty()
    val scheme = MaterialTheme.colorScheme
    val colors = RoomMateTheme.colors
    val softAlpha = if (colors.isDark) 0.22f else 0.12f

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 600.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.issue_expense_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )

            RmTextField(
                value = form.amountText,
                onValueChange = { onAmountChange(it.filter { ch -> ch.isDigit() }.take(13)) },
                label = stringResource(R.string.issue_expense_amount_label),
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )

            if (members.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.issue_expense_payer_label),
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.labelLarge,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    members.forEach { member ->
                        val isSelected = form.payerMemberId == member.id
                        Surface(
                            onClick = { if (!busy) onSelectPayer(member.id) },
                            shape = CircleShape,
                            color = if (isSelected) scheme.primary.copy(alpha = softAlpha) else colors.controlFill,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                MemberAvatar(name = member.displayName, size = 20.dp)
                                Text(
                                    text = expenseMemberName(roster?.myMemberId, member),
                                    color = if (isSelected) scheme.primary else scheme.onSurface,
                                    fontSize = 13.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                )
                            }
                        }
                    }
                }

                SplitEditorSection(
                    members = members,
                    myMemberId = roster?.myMemberId,
                    draft = form.split,
                    shares = form.shares,
                    status = form.previewStatus,
                    splitOk = form.splitOk,
                    previewing = form.previewing,
                    enabled = !busy,
                    onMode = onMode,
                    onToggleMember = onToggleMember,
                    onPercent = onPercent,
                    onFixed = onFixed,
                    onStep = onStep,
                    onShiftMonth = onShiftMonth,
                )
            }

            errorRes?.let { err ->
                Text(
                    text = stringResource(err),
                    color = scheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            RmButton(
                text = stringResource(R.string.issue_expense_submit),
                onClick = onSubmit,
                modifier = Modifier.fillMaxWidth(),
                enabled = form.splitOk && !busy && !form.previewing,
                loading = busy,
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}
