import { and, eq, inArray } from 'drizzle-orm';
import type { Database, Transaction } from '../../database/database.types.js';
import { roomDeposits } from '../../database/schema/index.js';

/**
 * Asks a member who just joined for the room's default deposit (F26). The
 * caller holds the room lock. Returns the amount, 0 when the room asks for none.
 */
export async function requestDefaultDeposit(
  tx: Transaction,
  room: { id: string; defaultDeposit: number },
  memberId: string,
): Promise<number> {
  if (room.defaultDeposit > 0) {
    await tx
      .insert(roomDeposits)
      .values({ roomId: room.id, memberId, amount: room.defaultDeposit });
  }
  return room.defaultDeposit;
}

/** Nobody waits for the deposit of someone who left. A paid one stays on record. */
export async function leaveDeposit(
  tx: Transaction,
  memberId: string,
): Promise<void> {
  await tx
    .update(roomDeposits)
    .set({ status: 'CANCELLED', rejectReason: null })
    .where(
      and(
        eq(roomDeposits.memberId, memberId),
        inArray(roomDeposits.status, ['UNPAID', 'PENDING']),
      ),
    );
}

/** What the landlord holds for the member, 0 when they have not paid a deposit. */
export async function paidDepositOf(
  db: Database | Transaction,
  memberId: string,
): Promise<number> {
  const [row] = await db
    .select({ amount: roomDeposits.amount })
    .from(roomDeposits)
    .where(
      and(eq(roomDeposits.memberId, memberId), eq(roomDeposits.status, 'PAID')),
    );
  return row?.amount ?? 0;
}
