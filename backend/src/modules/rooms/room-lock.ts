import { ForbiddenException } from '@nestjs/common';
import { eq } from 'drizzle-orm';
import type { RoomMembership } from '../../common/guards/access.types.js';
import type { Transaction } from '../../database/database.types.js';
import { rooms } from '../../database/schema/rooms.js';

/** Rechecks ownership after acquiring the same lock used by membership writers. */
export async function lockOwnedRoom(tx: Transaction, actor: RoomMembership) {
  const [room] = await tx
    .select()
    .from(rooms)
    .where(eq(rooms.id, actor.roomId))
    .for('update');
  if (room?.status !== 'ACTIVE' || room.ownerMemberId !== actor.id) {
    throw new ForbiddenException();
  }
  return room;
}
