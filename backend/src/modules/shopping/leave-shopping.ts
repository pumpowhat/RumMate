import { and, eq } from 'drizzle-orm';
import type { Transaction } from '../../database/database.types.js';
import { shoppingItems } from '../../database/schema/index.js';

/**
 * Releases any unbought shopping items claimed by a member who is leaving or
 * being removed from the room. Bought items keep their buyer as history.
 */
export async function leaveShopping(
  tx: Transaction,
  roomId: string,
  memberId: string,
): Promise<void> {
  await tx
    .update(shoppingItems)
    .set({ status: 'NEEDED', claimedByMemberId: null })
    .where(
      and(
        eq(shoppingItems.roomId, roomId),
        eq(shoppingItems.status, 'CLAIMED'),
        eq(shoppingItems.claimedByMemberId, memberId),
      ),
    );
}
