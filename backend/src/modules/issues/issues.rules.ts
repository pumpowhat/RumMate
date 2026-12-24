import type { IssueStatus } from './issues.dto.js';

const ISSUE_STATUS_RANK: Record<IssueStatus, number> = {
  NEW: 0,
  IN_PROGRESS: 1,
  DONE: 2,
};

export interface IssueActor {
  id: string;
  role: string;
}

export interface IssueExpenseActor extends IssueActor {
  permissions: readonly string[];
}

export interface IssueOwnership {
  reporterMemberId: string;
  assigneeMemberId: string | null;
}

/**
 * Forward-only status transitions (NEW -> IN_PROGRESS -> DONE, including NEW -> DONE).
 * Moving backwards (e.g., DONE -> NEW) is rejected with 409.
 */
export function canTransitionIssueStatus(
  from: IssueStatus,
  to: IssueStatus,
): boolean {
  return ISSUE_STATUS_RANK[to] >= ISSUE_STATUS_RANK[from];
}

/**
 * Room owner, issue reporter, or current assignee may assign/update/change status.
 */
export function canManageIssue(
  actor: IssueActor,
  issue: IssueOwnership,
): boolean {
  return (
    actor.role === 'OWNER' ||
    actor.id === issue.reporterMemberId ||
    (issue.assigneeMemberId !== null && actor.id === issue.assigneeMemberId)
  );
}

/**
 * Recording a repair expense requires both issue management rights and `expense.create`.
 */
export function canRecordIssueExpense(
  actor: IssueExpenseActor,
  issue: IssueOwnership,
): boolean {
  return (
    canManageIssue(actor, issue) &&
    (actor.role === 'OWNER' || actor.permissions.includes('expense.create'))
  );
}

export function hasUpdateContent(input: {
  body?: string | null;
  status?: IssueStatus | null;
  photoFileIds?: readonly string[] | null;
}): boolean {
  return (
    (typeof input.body === 'string' && input.body.trim().length > 0) ||
    input.status != null ||
    (Array.isArray(input.photoFileIds) && input.photoFileIds.length > 0)
  );
}
