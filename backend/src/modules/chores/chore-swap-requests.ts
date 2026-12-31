import { and, eq, inArray, ne, or, sql } from 'drizzle-orm';
import type { Transaction } from '../../database/database.types.js';
import { choreSwapRequests, chores } from '../../database/schema/household.js';

export interface CancelledSwap {
  id: string;
  roomId: string;
  requesterMemberId: string;
  offeredTitle: string;
}

/** Requests that would exchange any of these chores. */
export const swapsOf = (choreIds: string[]) =>
  or(
    inArray(choreSwapRequests.offeredChoreId, choreIds),
    inArray(choreSwapRequests.requestedChoreId, choreIds),
  );

/**
 * Cancels the open swap requests for chores that were just reassigned, moved,
 * submitted or deleted, so nobody accepts a deal that no longer holds. The
 * caller's transaction must hold the locks on those chores.
 */
export async function cancelChoreSwaps(
  tx: Transaction,
  choreIds: string[],
  exceptId?: string,
): Promise<CancelledSwap[]> {
  return tx
    .update(choreSwapRequests)
    .set({ status: 'CANCELLED', resolvedAt: sql`clock_timestamp()` })
    .from(chores)
    .where(
      and(
        eq(chores.id, choreSwapRequests.offeredChoreId),
        eq(choreSwapRequests.status, 'PENDING'),
        swapsOf(choreIds),
        exceptId ? ne(choreSwapRequests.id, exceptId) : undefined,
      ),
    )
    .returning({
      id: choreSwapRequests.id,
      roomId: choreSwapRequests.roomId,
      requesterMemberId: choreSwapRequests.requesterMemberId,
      offeredTitle: chores.title,
    });
}

/** Closes the open swap requests from and to a member who is leaving. */
export async function leaveChoreSwaps(tx: Transaction, memberId: string) {
  await tx
    .update(choreSwapRequests)
    .set({ status: 'CANCELLED', resolvedAt: sql`clock_timestamp()` })
    .where(
      and(
        eq(choreSwapRequests.status, 'PENDING'),
        or(
          eq(choreSwapRequests.requesterMemberId, memberId),
          eq(choreSwapRequests.recipientMemberId, memberId),
        ),
      ),
    );
}
