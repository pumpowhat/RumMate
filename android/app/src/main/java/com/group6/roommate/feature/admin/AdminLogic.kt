package com.group6.roommate.feature.admin

import androidx.annotation.StringRes
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.expense.UiText

@get:StringRes
internal val ReportReason.label: Int
    get() = when (this) {
        ReportReason.Spam -> R.string.report_reason_spam
        ReportReason.Harassment -> R.string.report_reason_harassment
        ReportReason.Inappropriate -> R.string.report_reason_inappropriate
        ReportReason.Scam -> R.string.report_reason_scam
        ReportReason.Other -> R.string.report_reason_other
    }

@get:StringRes
internal val ReportTarget.label: Int
    get() = when (this) {
        ReportTarget.Message -> R.string.report_target_message
        ReportTarget.Announcement -> R.string.report_target_announcement
        ReportTarget.User -> R.string.report_target_user
        ReportTarget.Room -> R.string.report_target_room
    }

/** How a closed report ended; null while it is open. */
@get:StringRes
internal val ContentReport.outcome: Int?
    get() = when {
        status == ReportStatus.Open -> null
        status == ReportStatus.Dismissed -> R.string.admin_outcome_dismissed
        action == ReportAction.ContentHidden -> R.string.admin_outcome_hidden
        action == ReportAction.UserLocked -> R.string.admin_outcome_locked
        else -> R.string.admin_outcome_resolved
    }

/** The decisions an open report offers. The server checks them again. */
internal val ContentReport.decisions: List<ReportDecision>
    get() = if (status != ReportStatus.Open) emptyList() else buildList {
        val content = targetType == ReportTarget.Message || targetType == ReportTarget.Announcement
        if (content && !target.hidden) add(ReportDecision(ReportStatus.Resolved, ReportAction.ContentHidden))
        if (target.author?.status == AccountStatus.Active) {
            add(ReportDecision(ReportStatus.Resolved, ReportAction.UserLocked))
        }
        add(ReportDecision(ReportStatus.Resolved, ReportAction.None))
        add(ReportDecision(ReportStatus.Dismissed, ReportAction.None))
    }

@get:StringRes
internal val ReportDecision.label: Int
    get() = when {
        status == ReportStatus.Dismissed -> R.string.admin_decide_dismiss
        action == ReportAction.ContentHidden -> R.string.admin_decide_hide
        action == ReportAction.UserLocked -> R.string.admin_decide_lock
        else -> R.string.admin_decide_resolve
    }

/** Only [ReportReason.Other] needs an explanation. */
internal fun reportNeedsDetail(reason: ReportReason, detail: String): Boolean =
    reason == ReportReason.Other && detail.isBlank()

/** [conflict] says what a 409 means for the call that failed. */
internal fun adminError(result: ApiResult<*>, @StringRes conflict: Int = R.string.admin_error_conflict) = UiText(
    when {
        result is ApiResult.NetworkError -> R.string.admin_error_network
        result !is ApiResult.HttpError -> R.string.admin_error_generic
        result.statusCode == 403 -> R.string.admin_error_forbidden
        result.statusCode == 404 -> R.string.admin_error_not_found
        result.statusCode == 409 -> conflict
        else -> R.string.admin_error_generic
    },
)
