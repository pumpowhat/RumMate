import { pickSuccessor, type Candidate } from '../members/ownership.js';

/** Why a leave request cannot be sent, or cannot be approved yet. */
export const LEAVE_BLOCKERS = [
  /** The member owes or is owed money. */
  'BALANCE',
  /** A payment they sent or received is not resolved. */
  'PAYMENTS',
  /** A fund contribution of theirs is not resolved. */
  'CONTRIBUTIONS',
  /** They hold someone's asset, or someone holds theirs. */
  'LOANS',
  /** Everyone else in the owner's room has a locked account. */
  'NO_SUCCESSOR',
] as const;
export type LeaveBlocker = (typeof LEAVE_BLOCKERS)[number];

export interface Dues {
  net: number;
  /** Pending payments the member sent, and those they still have to confirm. */
  pendingSent: number;
  pendingReceived: number;
  pendingPayments: number;
  pendingContributions: number;
  openLoans: number;
}

/** The balance once every pending payment is confirmed. */
export const expectedNet = (dues: Dues) =>
  dues.net + dues.pendingSent - dues.pendingReceived;

/** A request may wait for its payments to be confirmed, so they count here. */
export function submitBlockers(dues: Dues): LeaveBlocker[] {
  return [
    ...(expectedNet(dues) !== 0 ? (['BALANCE'] as const) : []),
    ...(dues.openLoans > 0 ? (['LOANS'] as const) : []),
  ];
}

export function approvalBlockers(dues: Dues): LeaveBlocker[] {
  return [
    ...(dues.net !== 0 ? (['BALANCE'] as const) : []),
    ...(dues.pendingPayments > 0 ? (['PAYMENTS'] as const) : []),
    ...(dues.pendingContributions > 0 ? (['CONTRIBUTIONS'] as const) : []),
    ...(dues.openLoans > 0 ? (['LOANS'] as const) : []),
  ];
}

/**
 * The member's part of what is left in the fund, in proportion to what the
 * current members put in, rounded down. The last member takes everything, so
 * an archived room's fund ends at zero.
 */
export function fundShare(fund: {
  balance: number;
  contributed: number;
  contributedByAll: number;
  alone: boolean;
}): number {
  if (fund.alone) return fund.balance;
  if (fund.contributedByAll <= 0) return 0;
  // The product can pass 2^53, so it is not computed with plain numbers.
  return Number(
    (BigInt(fund.balance) * BigInt(fund.contributed)) /
      BigInt(fund.contributedByAll),
  );
}

/**
 * Who reviews a request: the owner, or for the owner's own request the
 * member who takes over. The last member reviews their own. Null when only
 * locked accounts are left, which nobody can act for.
 */
export function reviewerOf(
  request: { memberId: string; successorMemberId: string | null },
  ownerMemberId: string | null,
  others: readonly Candidate[],
): string | null {
  if (request.memberId !== ownerMemberId) return ownerMemberId;
  if (others.length === 0) return request.memberId;
  return pickSuccessor(others, request.successorMemberId)?.memberId ?? null;
}
