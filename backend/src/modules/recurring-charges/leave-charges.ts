import { and, eq, inArray, ne, or, sql } from 'drizzle-orm';
import type { Transaction } from '../../database/database.types.js';
import {
  recurringCharges,
  recurringChargeShares,
} from '../../database/schema/finance.js';

/**
 * Takes a departing member out of the room's recurring charges (README §6.2).
 * Pauses the charges they paid and those whose split no longer works without
 * them, and returns those so the owner can be told after the commit.
 */
export async function leaveCharges(
  tx: Transaction,
  roomId: string,
  memberId: string,
): Promise<{ id: string; name: string }[]> {
  const left = await tx
    .delete(recurringChargeShares)
    .where(
      and(
        eq(recurringChargeShares.roomId, roomId),
        eq(recurringChargeShares.memberId, memberId),
      ),
    )
    .returning({ id: recurringChargeShares.chargeId });
  const ids = left.map((row) => row.id);
  const brokenSplit = and(
    inArray(recurringCharges.id, ids),
    or(
      inArray(recurringCharges.splitMode, ['PERCENT', 'FIXED']),
      sql`not exists (select 1 from ${recurringChargeShares} where ${recurringChargeShares.chargeId} = ${recurringCharges.id})`,
    ),
  );
  return tx
    .update(recurringCharges)
    .set({ status: 'PAUSED' })
    .where(
      and(
        eq(recurringCharges.roomId, roomId),
        ne(recurringCharges.status, 'ENDED'),
        or(
          eq(recurringCharges.payerMemberId, memberId),
          ids.length > 0 ? brokenSplit : undefined,
        ),
      ),
    )
    .returning({ id: recurringCharges.id, name: recurringCharges.name });
}
