import { ConflictException } from '@nestjs/common';
import { and, eq, inArray, isNull, or, sql } from 'drizzle-orm';
import type { Database, Transaction } from '../../database/database.types.js';
import {
  absences,
  assetLoans,
  assets,
  chores,
  fundTxns,
  leaveRequests,
  memberBalances,
  payments,
  roomMembers,
} from '../../database/schema/index.js';
import { leaveChoreSwaps } from '../chores/chore-swap-requests.js';
import { leaveRotations } from '../chores/rotation-turns.js';
import { leaveDeposit } from '../deposits/deposit-requests.js';
import { leaveEvents } from '../events/leave-events.js';
import { leaveIssues, type UnassignedIssue } from '../issues/leave-issues.js';
import { leaveCharges } from '../recurring-charges/leave-charges.js';
import { leaveShopping } from '../shopping/leave-shopping.js';
import { replaceSuccessor, type MovedReview } from './ownership.js';

/** What a departure changed for others, to announce after the commit. */
export interface Departure {
  pausedCharges: { id: string; name: string }[];
  unassignedIssues: UnassignedIssue[];
  eventIds: string[];
  movedReview: MovedReview | null;
}

/** Loans that must be returned before the borrower or the asset's owner leaves. */
export const openLoansOf = (memberId: string) =>
  and(
    inArray(assetLoans.status, ['BORROWED', 'RETURN_PENDING']),
    or(
      eq(assetLoans.borrowerMemberId, memberId),
      eq(assets.ownerMemberId, memberId),
    ),
  );

export async function countOpenLoans(
  db: Database | Transaction,
  memberId: string,
): Promise<number> {
  const [row] = await db
    .select({ count: sql<number>`count(*)::int` })
    .from(assetLoans)
    .innerJoin(assets, eq(assets.id, assetLoans.assetId))
    .where(openLoansOf(memberId));
  return row.count;
}

/**
 * Nobody goes while owing, being owed or holding someone's things (README
 * §6.1). Locks the balance, so it stays settled until the commit.
 */
export async function requireSettled(
  tx: Transaction,
  memberId: string,
): Promise<void> {
  const [balance] = await tx
    .select({ net: memberBalances.net })
    .from(memberBalances)
    .where(eq(memberBalances.memberId, memberId))
    .for('update');
  if (balance && balance.net !== 0) {
    throw new ConflictException('Member must settle their balance first');
  }
  const pendingPayments = await tx.$count(
    payments,
    and(
      eq(payments.status, 'PENDING'),
      or(
        eq(payments.fromMemberId, memberId),
        eq(payments.toMemberId, memberId),
      ),
    ),
  );
  if (pendingPayments > 0) {
    throw new ConflictException('Member has pending payments');
  }
  const pendingContributions = await tx.$count(
    fundTxns,
    and(eq(fundTxns.memberId, memberId), eq(fundTxns.status, 'PENDING')),
  );
  if (pendingContributions > 0) {
    throw new ConflictException('Member has pending fund contributions');
  }
  if ((await countOpenLoans(tx, memberId)) > 0) {
    throw new ConflictException('Member has assets that are still on loan');
  }
}

/**
 * Ends a settled membership and hands over what the member was responsible
 * for. They must not be the owner, and the caller holds the room lock.
 */
export async function departMember(
  tx: Transaction,
  roomId: string,
  memberId: string,
  status: 'LEFT' | 'REMOVED',
): Promise<Departure> {
  const now = sql`clock_timestamp()`;
  // Their open requests would otherwise wait in a queue for someone no longer here.
  await tx
    .update(absences)
    .set({ status: 'CANCELLED', resolvedAt: now })
    .where(
      and(eq(absences.memberId, memberId), eq(absences.status, 'PENDING')),
    );
  await tx
    .update(leaveRequests)
    .set({ status: 'CANCELLED', resolvedAt: now })
    .where(
      and(
        eq(leaveRequests.memberId, memberId),
        eq(leaveRequests.status, 'PENDING'),
      ),
    );
  await tx
    .update(roomMembers)
    .set({ status, leftAt: now })
    .where(eq(roomMembers.id, memberId));

  await leaveChoreSwaps(tx, memberId);
  await leaveRotations(tx, memberId);
  // Upcoming turns went to the others. What is left has no queue to follow
  // (manual chores and turns that are already due), so the owner reassigns it.
  await tx
    .update(chores)
    .set({ assigneeMemberId: null })
    .where(
      and(
        eq(chores.roomId, roomId),
        eq(chores.assigneeMemberId, memberId),
        eq(chores.status, 'TODO'),
        isNull(chores.deletedAt),
      ),
    );
  await leaveShopping(tx, roomId, memberId);
  await leaveDeposit(tx, memberId);
  // They take their own things along.
  await tx
    .update(assets)
    .set({ archivedAt: now })
    .where(
      and(
        eq(assets.roomId, roomId),
        eq(assets.ownerMemberId, memberId),
        isNull(assets.archivedAt),
      ),
    );
  return {
    eventIds: await leaveEvents(tx, roomId, memberId),
    pausedCharges: await leaveCharges(tx, roomId, memberId),
    unassignedIssues: await leaveIssues(tx, roomId, memberId),
    movedReview: await replaceSuccessor(tx, roomId, memberId),
  };
}
