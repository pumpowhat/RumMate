import {
  canManageIssue,
  canRecordIssueExpense,
  canTransitionIssueStatus,
  hasUpdateContent,
} from './issues.rules.js';

describe('issues.rules', () => {
  describe('canTransitionIssueStatus (convention 1A: forward-only)', () => {
    it('allows moving forward and keeping the same status', () => {
      expect(canTransitionIssueStatus('NEW', 'NEW')).toBe(true);
      expect(canTransitionIssueStatus('NEW', 'IN_PROGRESS')).toBe(true);
      expect(canTransitionIssueStatus('NEW', 'DONE')).toBe(true);
      expect(canTransitionIssueStatus('IN_PROGRESS', 'IN_PROGRESS')).toBe(true);
      expect(canTransitionIssueStatus('IN_PROGRESS', 'DONE')).toBe(true);
      expect(canTransitionIssueStatus('DONE', 'DONE')).toBe(true);
    });

    it('rejects any backwards status transition', () => {
      expect(canTransitionIssueStatus('IN_PROGRESS', 'NEW')).toBe(false);
      expect(canTransitionIssueStatus('DONE', 'IN_PROGRESS')).toBe(false);
      expect(canTransitionIssueStatus('DONE', 'NEW')).toBe(false);
    });
  });

  describe('canManageIssue (convention 2B: owner, reporter, or assignee)', () => {
    const issue = {
      reporterMemberId: 'reporter-1',
      assigneeMemberId: 'assignee-1',
    };

    it('allows the room owner, the reporter, and the assignee', () => {
      expect(canManageIssue({ id: 'owner-1', role: 'OWNER' }, issue)).toBe(
        true,
      );
      expect(canManageIssue({ id: 'reporter-1', role: 'MEMBER' }, issue)).toBe(
        true,
      );
      expect(canManageIssue({ id: 'assignee-1', role: 'MEMBER' }, issue)).toBe(
        true,
      );
    });

    it('rejects an unrelated member', () => {
      expect(canManageIssue({ id: 'other-1', role: 'MEMBER' }, issue)).toBe(
        false,
      );
      expect(
        canManageIssue(
          { id: 'other-1', role: 'MEMBER' },
          { reporterMemberId: 'reporter-1', assigneeMemberId: null },
        ),
      ).toBe(false);
    });
  });

  describe('canRecordIssueExpense (convention 3A: manager + expense.create)', () => {
    const issue = {
      reporterMemberId: 'reporter-1',
      assigneeMemberId: 'assignee-1',
    };

    it('allows owner even without explicit permission entry', () => {
      expect(
        canRecordIssueExpense(
          { id: 'owner-1', role: 'OWNER', permissions: [] },
          issue,
        ),
      ).toBe(true);
    });

    it('allows reporter or assignee when they hold expense.create', () => {
      expect(
        canRecordIssueExpense(
          { id: 'reporter-1', role: 'MEMBER', permissions: ['expense.create'] },
          issue,
        ),
      ).toBe(true);
      expect(
        canRecordIssueExpense(
          { id: 'assignee-1', role: 'MEMBER', permissions: ['expense.create'] },
          issue,
        ),
      ).toBe(true);
    });

    it('rejects reporter/assignee without expense.create and unrelated members', () => {
      expect(
        canRecordIssueExpense(
          { id: 'reporter-1', role: 'MEMBER', permissions: [] },
          issue,
        ),
      ).toBe(false);
      expect(
        canRecordIssueExpense(
          { id: 'other-1', role: 'MEMBER', permissions: ['expense.create'] },
          issue,
        ),
      ).toBe(false);
    });
  });

  describe('hasUpdateContent', () => {
    it('requires a non-blank body, a status, or at least one photo', () => {
      expect(hasUpdateContent({})).toBe(false);
      expect(hasUpdateContent({ body: '   ', photoFileIds: [] })).toBe(false);
      expect(hasUpdateContent({ body: 'Đã gọi thợ' })).toBe(true);
      expect(hasUpdateContent({ status: 'IN_PROGRESS' })).toBe(true);
      expect(hasUpdateContent({ photoFileIds: ['file-1'] })).toBe(true);
    });
  });
});
