import type { Candidate } from '../members/ownership.js';
import {
  approvalBlockers,
  expectedNet,
  fundShare,
  reviewerOf,
  submitBlockers,
  type Dues,
} from './leave.rules.js';

const settled: Dues = {
  net: 0,
  pendingSent: 0,
  pendingReceived: 0,
  pendingPayments: 0,
  pendingContributions: 0,
  openLoans: 0,
};

describe('leave blockers', () => {
  it('lets a request wait for a payment that settles the balance', () => {
    const dues = {
      ...settled,
      net: -120_000,
      pendingSent: 120_000,
      pendingPayments: 1,
    };
    expect(expectedNet(dues)).toBe(0);
    expect(submitBlockers(dues)).toEqual([]);
    expect(approvalBlockers(dues)).toEqual(['BALANCE', 'PAYMENTS']);
  });

  it('counts money the member still has to receive', () => {
    const owed = { ...settled, net: 50_000 };
    expect(submitBlockers(owed)).toEqual(['BALANCE']);
    expect(submitBlockers({ ...owed, pendingReceived: 50_000 })).toEqual([]);
    expect(submitBlockers({ ...owed, pendingReceived: 20_000 })).toEqual([
      'BALANCE',
    ]);
  });

  it('blocks on loans both times, and on contributions only at approval', () => {
    const dues = { ...settled, openLoans: 1, pendingContributions: 1 };
    expect(submitBlockers(dues)).toEqual(['LOANS']);
    expect(approvalBlockers(dues)).toEqual(['CONTRIBUTIONS', 'LOANS']);
    expect(approvalBlockers(settled)).toEqual([]);
  });
});

describe('fundShare', () => {
  it('follows what each member put in and rounds down', () => {
    const fund = { balance: 250_000, contributedByAll: 800_000, alone: false };
    expect(fundShare({ ...fund, contributed: 200_000 })).toBe(62_500);
    expect(fundShare({ ...fund, contributed: 0 })).toBe(0);
    expect(
      fundShare({
        balance: 100,
        contributed: 1,
        contributedByAll: 3,
        alone: false,
      }),
    ).toBe(33);
  });

  it('gives the last member everything, even without contributions', () => {
    expect(
      fundShare({
        balance: 70_000,
        contributed: 0,
        contributedByAll: 0,
        alone: true,
      }),
    ).toBe(70_000);
    expect(
      fundShare({
        balance: 70_000,
        contributed: 0,
        contributedByAll: 0,
        alone: false,
      }),
    ).toBe(0);
  });

  it('stays exact when the product passes 2^53', () => {
    expect(
      fundShare({
        balance: 999_999_999,
        contributed: 999_999_997,
        contributedByAll: 999_999_999,
        alone: false,
      }),
    ).toBe(999_999_997);
  });
});

describe('reviewerOf', () => {
  const person = (memberId: string, canSignIn = true): Candidate => ({
    memberId,
    userId: memberId,
    displayName: memberId,
    joinedAt: new Date(0),
    canSignIn,
  });
  const byOwner = { memberId: 'owner', successorMemberId: 'late' };

  it('is the owner, or the successor when the owner leaves', () => {
    const others = [person('early'), person('late')];
    expect(
      reviewerOf({ memberId: 'x', successorMemberId: null }, 'owner', others),
    ).toBe('owner');
    expect(reviewerOf(byOwner, 'owner', others)).toBe('late');
  });

  it('falls back to the longest-staying member who can sign in', () => {
    expect(
      reviewerOf(byOwner, 'owner', [
        person('locked', false),
        person('early'),
        person('late', false),
      ]),
    ).toBe('early');
    expect(reviewerOf(byOwner, 'owner', [person('locked', false)])).toBeNull();
  });

  it('is the owner themselves when nobody else is left', () => {
    expect(reviewerOf(byOwner, 'owner', [])).toBe('owner');
  });
});
