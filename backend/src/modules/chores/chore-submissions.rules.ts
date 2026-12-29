import {
  Permission,
  type RoomMembership,
} from '../../common/guards/access.types.js';
import type {
  ChoreStatusValue,
  SubmissionStatus,
} from './chore-submissions.dto.js';

export type ChoreActor = Pick<RoomMembership, 'id' | 'role' | 'permissions'>;

export function hasChoreReviewPermission(actor: ChoreActor): boolean {
  return (
    actor.role === 'OWNER' ||
    actor.permissions.includes(Permission.ChoreAssign)
  );
}

export function canSubmitChore(
  actor: Pick<ChoreActor, 'id'>,
  chore: { status: ChoreStatusValue; assigneeMemberId: string | null },
): boolean {
  return chore.status === 'TODO' && chore.assigneeMemberId === actor.id;
}

export function canReviewSubmission(
  actor: ChoreActor,
  submission: { status: SubmissionStatus; submittedByMemberId: string },
): boolean {
  return (
    hasChoreReviewPermission(actor) &&
    submission.status === 'PENDING' &&
    submission.submittedByMemberId !== actor.id
  );
}

export function isOwnerAutoApprove(actor: Pick<ChoreActor, 'role'>): boolean {
  return actor.role === 'OWNER';
}

export function isOnTime(submittedAt: Date, dueAt: Date): boolean {
  return submittedAt.getTime() <= dueAt.getTime();
}

export function computeOnTimeRate(
  approved: number,
  onTime: number,
): number | null {
  if (approved <= 0) return null;
  return Math.round((onTime / approved) * 1000) / 1000;
}
