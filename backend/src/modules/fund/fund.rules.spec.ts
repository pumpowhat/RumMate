import {
  canApproveFund,
  canManageFund,
  canReviewContribution,
  contributionStatus,
} from './fund.rules.js';

const owner = { id: 'owner', role: 'OWNER' as const, permissions: [] };
const member = (...permissions: string[]) => ({
  id: 'member',
  role: 'MEMBER' as const,
  permissions,
});

describe('fund rules', () => {
  it('lets the owner and permission holders manage and approve', () => {
    expect(canManageFund(owner)).toBe(true);
    expect(canApproveFund(owner)).toBe(true);
    expect(canManageFund(member('fund.manage'))).toBe(true);
    expect(canApproveFund(member('fund.manage'))).toBe(false);
    expect(canManageFund(member('payment.approve'))).toBe(false);
    expect(canApproveFund(member('payment.approve'))).toBe(true);
    expect(canManageFund(member())).toBe(false);
  });

  it('never lets a contributor review their own contribution', () => {
    const approver = member('payment.approve');
    expect(canReviewContribution(approver, 'other')).toBe(true);
    expect(canReviewContribution(approver, approver.id)).toBe(false);
    expect(canReviewContribution(owner, owner.id)).toBe(false);
  });

  it.each([
    [100_000, 100_000, 0, 'PAID'],
    [100_000, 150_000, 50_000, 'PAID'],
    [100_000, 40_000, 0, 'PARTIAL'],
    [100_000, 40_000, 60_000, 'PENDING'],
    [100_000, 0, 100_000, 'PENDING'],
    [100_000, 0, 0, 'UNPAID'],
    // No target set: any contribution counts.
    [0, 20_000, 0, 'PAID'],
    [0, 0, 0, 'UNPAID'],
  ])(
    'target %i, confirmed %i, pending %i is %s',
    (target, confirmed, pending, status) => {
      expect(contributionStatus(target, confirmed, pending)).toBe(status);
    },
  );
});
