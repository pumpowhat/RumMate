package com.group6.roommate.feature.issue

import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.notification.notificationRoute
import com.group6.roommate.ui.components.RmStatus
import com.group6.roommate.ui.navigation.RmRoutes
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IssueLogicTest {
    @Test
    fun newIssueRequiresNonBlankTitleDescriptionAndLocation() {
        assertFalse(canSubmitNewIssue("", "Mô tả", "Bếp"))
        assertFalse(canSubmitNewIssue("   ", "Mô tả", "Bếp"))
        assertFalse(canSubmitNewIssue("Hỏng vòi", "   ", "Bếp"))
        assertFalse(canSubmitNewIssue("Hỏng vòi", "Mô tả", ""))
        assertTrue(canSubmitNewIssue("Hỏng vòi", "Rỉ nước liên tục", "Bếp"))
    }

    @Test
    fun issueUpdateRequiresBodyStatusOrPhoto() {
        assertFalse(canSubmitIssueUpdate("  ", null, 0))
        assertTrue(canSubmitIssueUpdate("Đã gọi thợ", null, 0))
        assertTrue(canSubmitIssueUpdate("", IssueStatus.InProgress, 0))
        assertTrue(canSubmitIssueUpdate("", null, 1))
    }

    @Test
    fun forwardOnlyNextStatusesMatchConvention1A() {
        assertEquals(
            listOf(IssueStatus.InProgress, IssueStatus.Done),
            allowedNextStatuses(IssueStatus.New),
        )
        assertEquals(
            listOf(IssueStatus.Done),
            allowedNextStatuses(IssueStatus.InProgress),
        )
        assertEquals(
            emptyList<IssueStatus>(),
            allowedNextStatuses(IssueStatus.Done),
        )
    }

    @Test
    fun stepIndexAndStatusChipMapAllThreeStatuses() {
        assertEquals(0, issueStepIndex(IssueStatus.New))
        assertEquals(1, issueStepIndex(IssueStatus.InProgress))
        assertEquals(2, issueStepIndex(IssueStatus.Done))
        assertEquals(RmStatus.IssueNew, issueStatusChip(IssueStatus.New))
        assertEquals(RmStatus.IssueInProgress, issueStatusChip(IssueStatus.InProgress))
        assertEquals(RmStatus.Done, issueStatusChip(IssueStatus.Done))
    }

    @Test
    fun mapsHttpAndNetworkErrorsClearly() {
        assertEquals(
            R.string.issue_error_forbidden,
            issueErrorMessage(ApiResult.HttpError(403, null)),
        )
        assertEquals(
            R.string.issue_error_status_backwards,
            issueErrorMessage(ApiResult.HttpError(409, null), IssueErrorContext.Update),
        )
        assertEquals(
            R.string.issue_error_expense_exists,
            issueErrorMessage(ApiResult.HttpError(409, null), IssueErrorContext.Expense),
        )
        assertEquals(
            R.string.issue_error_invalid_reference,
            issueErrorMessage(ApiResult.HttpError(422, null)),
        )
        assertEquals(
            R.string.issue_error_offline,
            issueErrorMessage(ApiResult.NetworkError(IOException("offline"))),
        )
    }

    @Test
    fun issueNotificationsRouteToDetailOrList() {
        assertEquals(RmRoutes.IssueDetail("i9"), notificationRoute("issue.unassigned", mapOf("issueId" to "i9")))
        assertEquals(
            RmRoutes.IssueDetail("issue-42"),
            notificationRoute("issue.created", mapOf("issueId" to "issue-42")),
        )
        assertEquals(
            RmRoutes.IssueDetail("issue-99"),
            notificationRoute("issue.assigned", mapOf("issueId" to "issue-99")),
        )
        assertEquals(
            RmRoutes.Issues,
            notificationRoute("issue.created", emptyMap()),
        )
    }
}
