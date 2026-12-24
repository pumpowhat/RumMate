package com.group6.roommate.feature.issue

import androidx.annotation.StringRes
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.stay.RoomZone
import com.group6.roommate.ui.components.RmStatus
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

/** The longest texts the server accepts. */
internal const val MAX_ISSUE_TITLE = 150
internal const val MAX_ISSUE_LOCATION = 120
internal const val MAX_ISSUE_TEXT = 2000

internal enum class IssueErrorContext { General, Update, Expense }

internal fun canSubmitNewIssue(title: String, description: String, location: String): Boolean =
    title.isNotBlank() && description.isNotBlank() && location.isNotBlank()

internal fun canSubmitIssueUpdate(body: String, status: IssueStatus?, photoCount: Int): Boolean =
    body.isNotBlank() || status != null || photoCount > 0

internal fun allowedNextStatuses(current: IssueStatus): List<IssueStatus> = when (current) {
    IssueStatus.New -> listOf(IssueStatus.InProgress, IssueStatus.Done)
    IssueStatus.InProgress -> listOf(IssueStatus.Done)
    IssueStatus.Done -> emptyList()
}

internal fun issueStepIndex(status: IssueStatus): Int = when (status) {
    IssueStatus.New -> 0
    IssueStatus.InProgress -> 1
    IssueStatus.Done -> 2
}

internal fun issueStatusChip(status: IssueStatus): RmStatus = when (status) {
    IssueStatus.New -> RmStatus.IssueNew
    IssueStatus.InProgress -> RmStatus.IssueInProgress
    IssueStatus.Done -> RmStatus.Done
}

@StringRes
internal fun issueStatusLabel(status: IssueStatus): Int = when (status) {
    IssueStatus.New -> R.string.status_issue_new
    IssueStatus.InProgress -> R.string.status_issue_in_progress
    IssueStatus.Done -> R.string.status_done
}

@StringRes
internal fun issueErrorMessage(
    result: ApiResult<*>,
    context: IssueErrorContext = IssueErrorContext.General,
): Int = when (result) {
    is ApiResult.NetworkError -> R.string.issue_error_offline
    is ApiResult.HttpError -> when (result.statusCode) {
        403 -> R.string.issue_error_forbidden
        409 -> when (context) {
            IssueErrorContext.Expense -> R.string.issue_error_expense_exists
            IssueErrorContext.Update -> R.string.issue_error_status_backwards
            IssueErrorContext.General -> R.string.issue_error_generic
        }
        422 -> R.string.issue_error_invalid_reference
        else -> R.string.issue_error_generic
    }
    is ApiResult.Success -> R.string.issue_error_generic
}

private val viLocale = Locale.forLanguageTag("vi-VN")
private val shortDateFormat = DateTimeFormatter.ofPattern("dd/MM", viLocale).withZone(RoomZone)
private val dateTimeFormat = DateTimeFormatter.ofPattern("HH:mm · dd/MM", viLocale).withZone(RoomZone)
private val scheduleFormat = DateTimeFormatter.ofPattern("HH:mm · E dd/MM", viLocale).withZone(RoomZone)

internal fun formatIssueShortDate(iso: String): String = parseIso(iso)?.let(shortDateFormat::format) ?: iso

internal fun formatIssueDateTime(iso: String): String = parseIso(iso)?.let(dateTimeFormat::format) ?: iso

internal fun formatIssueSchedule(iso: String): String = parseIso(iso)?.let(scheduleFormat::format) ?: iso

private fun parseIso(iso: String): Instant? = try {
    Instant.parse(iso)
} catch (_: DateTimeParseException) {
    null
}
