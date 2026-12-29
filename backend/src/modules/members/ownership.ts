import { and, asc, eq, ne, sql } from 'drizzle-orm';
import type { Transaction } from '../../database/database.types.js';
import { PERMISSIONS, type Permission } from '../../database/schema/enums.js';
import { users } from '../../database/schema/identity.js';
import {
  permissionLogs,
  roomMembers,
  rooms,
} from '../../database/schema/rooms.js';
import {
  leaveRequests,
  ownershipTransfers,
} from '../../database/schema/stays.js';

/** A plain member's permissions, as the `room_members.permissions` column default. */
const MEMBER_PERMISSIONS: Permission[] = ['expense.create'];

// The database requires bytewise canonical order for the log's ASCII keys.
export const byKey = (a: string, b: string) => (a < b ? -1 : a > b ? 1 : 0);

export interface Candidate {
  memberId: string;
  userId: string;
  displayName: string;
  joinedAt: Date;
  /** False when the account is locked, so they cannot act for the room. */
  canSignIn: boolean;
}

/**
 * The room's other active members, longest-staying first (README §7.7): the
 * earliest join, ties broken by the earliest account.
 */
export async function otherActiveMembers(
  tx: Pick<Transaction, 'select'>,
  roomId: string,
  memberId: string,
): Promise<Candidate[]> {
  const rows = await tx
    .select({
      memberId: roomMembers.id,
      userId: users.id,
      displayName: users.displayName,
      joinedAt: roomMembers.joinedAt,
      status: users.status,
    })
    .from(roomMembers)
    .innerJoin(users, eq(users.id, roomMembers.userId))
    .where(
      and(
        eq(roomMembers.roomId, roomId),
        eq(roomMembers.status, 'ACTIVE'),
        ne(roomMembers.id, memberId),
      ),
    )
    .orderBy(asc(roomMembers.joinedAt), asc(users.createdAt), asc(users.id));
  return rows.map(({ status, ...row }) => ({
    ...row,
    canSignIn: status === 'ACTIVE',
  }));
}

/** The chosen successor while they can take over, otherwise the longest-staying member who can. */
export function pickSuccessor(
  others: readonly Candidate[],
  chosenMemberId?: string | null,
): Candidate | undefined {
  const eligible = others.filter((member) => member.canSignIn);
  return (
    eligible.find((member) => member.memberId === chosenMemberId) ?? eligible[0]
  );
}

/** Stores `after` (sorted) and logs the change; the caller holds the room lock. */
export async function setPermissions(
  tx: Transaction,
  change: {
    roomId: string;
    memberId: string;
    changedByMemberId: string;
    before: string[];
    after: string[];
  },
) {
  const { memberId, after } = change;
  const [updated] = await tx
    .update(roomMembers)
    .set({ permissions: after })
    .where(eq(roomMembers.id, memberId))
    .returning();
  await tx
    .insert(permissionLogs)
    .values({ ...change, createdAt: sql`clock_timestamp()` });
  return updated;
}

type TransferReason =
  | { reason: 'MANUAL' }
  | { reason: 'LEAVE'; leaveRequestId: string }
  | { reason: 'ACCOUNT_LOCKED' };

/**
 * Moves ownership between two active members and records it. Permissions
 * follow the role, like a new room's owner and a new member. The caller holds
 * the room lock.
 */
export async function transferOwnership(
  tx: Transaction,
  roomId: string,
  fromMemberId: string,
  toMemberId: string,
  reason: TransferReason,
): Promise<void> {
  // The unique active-owner index is immediate, while the owner FK is deferred.
  for (const [memberId, role, permissions] of [
    [fromMemberId, 'MEMBER', MEMBER_PERMISSIONS],
    [toMemberId, 'OWNER', PERMISSIONS],
  ] as const) {
    const [member] = await tx
      .update(roomMembers)
      .set({ role })
      .where(eq(roomMembers.id, memberId))
      .returning({ permissions: roomMembers.permissions });
    const before = member.permissions.toSorted(byKey);
    const after = [...permissions].sort(byKey);
    if (before.join() !== after.join()) {
      await setPermissions(tx, {
        roomId,
        memberId,
        changedByMemberId: fromMemberId,
        before,
        after,
      });
    }
  }
  await tx
    .update(rooms)
    .set({ ownerMemberId: toMemberId })
    .where(eq(rooms.id, roomId));
  await tx.insert(ownershipTransfers).values({
    roomId,
    fromMemberId,
    toMemberId,
    ...reason,
    initiatedByMemberId: reason.reason === 'MANUAL' ? fromMemberId : null,
    createdAt: sql`clock_timestamp()`,
  });
  // Only an owner's request has a successor: once they are a plain member,
  // the new owner reviews it.
  await tx
    .update(leaveRequests)
    .set({ successorMemberId: null })
    .where(
      and(
        eq(leaveRequests.memberId, fromMemberId),
        eq(leaveRequests.status, 'PENDING'),
      ),
    );
}

export interface MovedReview {
  leaveRequestId: string;
  requesterName: string;
  /** Who reviews it now, or null when only the owner is left. */
  reviewerMemberId: string | null;
}

/**
 * Points the owner's pending leave request at someone else when its chosen
 * successor stops being eligible (README §7.7). Call it after their membership
 * ended or their account was locked, holding the room lock.
 */
export async function replaceSuccessor(
  tx: Transaction,
  roomId: string,
  memberId: string,
): Promise<MovedReview | null> {
  const [pending] = await tx
    .select({
      id: leaveRequests.id,
      memberId: leaveRequests.memberId,
      requesterName: users.displayName,
    })
    .from(leaveRequests)
    .innerJoin(roomMembers, eq(roomMembers.id, leaveRequests.memberId))
    .innerJoin(users, eq(users.id, roomMembers.userId))
    .where(
      and(
        eq(leaveRequests.roomId, roomId),
        eq(leaveRequests.successorMemberId, memberId),
        eq(leaveRequests.status, 'PENDING'),
      ),
    )
    .for('update', { of: leaveRequests });
  if (!pending) return null;
  const next = pickSuccessor(
    await otherActiveMembers(tx, roomId, pending.memberId),
  );
  const reviewerMemberId = next?.memberId ?? null;
  await tx
    .update(leaveRequests)
    .set({ successorMemberId: reviewerMemberId })
    .where(eq(leaveRequests.id, pending.id));
  return {
    leaveRequestId: pending.id,
    requesterName: pending.requesterName,
    reviewerMemberId,
  };
}
