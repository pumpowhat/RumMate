import { and, eq, gt, inArray, sql } from 'drizzle-orm';
import type { Transaction } from '../../database/database.types.js';
import { eventParticipants, events } from '../../database/schema/index.js';

/**
 * Removes a departing member from upcoming events in the room.
 * Past events retain their participant rows as history.
 */
export async function leaveEvents(
  tx: Transaction,
  roomId: string,
  memberId: string,
): Promise<string[]> {
  const upcoming = tx
    .select({ id: events.id })
    .from(events)
    .where(and(eq(events.roomId, roomId), gt(events.startsAt, sql`now()`)));

  const removed = await tx
    .delete(eventParticipants)
    .where(
      and(
        eq(eventParticipants.roomId, roomId),
        eq(eventParticipants.memberId, memberId),
        inArray(eventParticipants.eventId, upcoming),
      ),
    )
    .returning({ eventId: eventParticipants.eventId });

  return removed.map((row) => row.eventId);
}
