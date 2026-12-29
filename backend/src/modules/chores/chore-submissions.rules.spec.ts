import { describe, expect, it } from 'vitest';
import {
  canReviewSubmission,
  canSubmitChore,
  computeOnTimeRate,
  isOnTime,
  isOwnerAutoApprove,
} from './chore-submissions.rules.js';

describe('chore submission rules', () => {
  const owner = { id: 'm-owner', role: 'OWNER' as const, permissions: [] };
  const assigner = {
    id: 'm-assigner',
    role: 'MEMBER' as const,
    permissions: ['chore.assign' as const],
  };
  const member = {
    id: 'm-member',
    role: 'MEMBER' as const,
    permissions: [],
  };

  it('allows only assignee to submit a TODO chore', () => {
    expect(
      canSubmitChore(member, { status: 'TODO', assigneeMemberId: member.id }),
    ).toBe(true);
    expect(
      canSubmitChore(assigner, { status: 'TODO', assigneeMemberId: member.id }),
    ).toBe(false);
    expect(
      canSubmitChore(member, {
        status: 'SUBMITTED',
        assigneeMemberId: member.id,
      }),
    ).toBe(false);
    expect(
      canSubmitChore(member, { status: 'DONE', assigneeMemberId: member.id }),
    ).toBe(false);
  });

  it('allows only owner or chore.assign to review others PENDING submissions', () => {
    const pendingByMember = {
      status: 'PENDING' as const,
      submittedByMemberId: member.id,
    };
    const pendingByAssigner = {
      status: 'PENDING' as const,
      submittedByMemberId: assigner.id,
    };

    expect(canReviewSubmission(owner, pendingByMember)).toBe(true);
    expect(canReviewSubmission(assigner, pendingByMember)).toBe(true);
    expect(canReviewSubmission(member, pendingByMember)).toBe(false);
    expect(canReviewSubmission(assigner, pendingByAssigner)).toBe(false);
    expect(
      canReviewSubmission(owner, { ...pendingByMember, status: 'APPROVED' }),
    ).toBe(false);
  });

  it('auto-approves only owner submissions', () => {
    expect(isOwnerAutoApprove(owner)).toBe(true);
    expect(isOwnerAutoApprove(assigner)).toBe(false);
    expect(isOwnerAutoApprove(member)).toBe(false);
  });

  it('computes on-time status and rate cleanly', () => {
    const due = new Date('2026-12-28T13:00:00Z');
    expect(isOnTime(new Date('2026-12-28T12:59:59Z'), due)).toBe(true);
    expect(isOnTime(new Date('2026-12-28T13:00:00Z'), due)).toBe(true);
    expect(isOnTime(new Date('2026-12-28T13:00:01Z'), due)).toBe(false);

    expect(computeOnTimeRate(0, 0)).toBeNull();
    expect(computeOnTimeRate(2, 2)).toBe(1);
    expect(computeOnTimeRate(2, 1)).toBe(0.5);
    expect(computeOnTimeRate(3, 2)).toBe(0.667);
  });
});
