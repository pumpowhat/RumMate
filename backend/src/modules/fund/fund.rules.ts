import {
  Permission,
  type RoomMembership,
} from '../../common/guards/access.types.js';

type Actor = Pick<RoomMembership, 'id' | 'role' | 'permissions'>;

const can = (actor: Pick<Actor, 'role' | 'permissions'>, key: Permission) =>
  actor.role === 'OWNER' || actor.permissions.includes(key);

/** Records entries directly, spends and sets the monthly target (README §7.6). */
export const canManageFund = (actor: Pick<Actor, 'role' | 'permissions'>) =>
  can(actor, Permission.FundManage);

export const canApproveFund = (actor: Pick<Actor, 'role' | 'permissions'>) =>
  can(actor, Permission.PaymentApprove);

/** Someone other than the contributor has to say the money arrived. */
export const canReviewContribution = (actor: Actor, contributorId: string) =>
  canApproveFund(actor) && actor.id !== contributorId;

export const CONTRIBUTION_STATUSES = [
  'PAID',
  'PENDING',
  'PARTIAL',
  'UNPAID',
] as const;
export type ContributionStatus = (typeof CONTRIBUTION_STATUSES)[number];

/** Where a member stands for a month, against the monthly target per person. */
export function contributionStatus(
  target: number,
  confirmed: number,
  pending: number,
): ContributionStatus {
  if (confirmed > 0 && confirmed >= target) return 'PAID';
  if (pending > 0) return 'PENDING';
  return confirmed > 0 ? 'PARTIAL' : 'UNPAID';
}
