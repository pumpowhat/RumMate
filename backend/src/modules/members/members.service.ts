import { Injectable } from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { and, eq } from 'drizzle-orm';
import type { RoomMembership } from '../../common/guards/access.types.js';
import type { RoomMembershipReader } from '../../common/guards/room-membership-reader.js';
import type { Database } from '../../database/database.types.js';
import { roomMembers } from '../../database/schema/rooms.js';

@Injectable()
export class MembersService implements RoomMembershipReader {
  constructor(@InjectDrizzle() private readonly db: Database) {}

  async findActiveMember(
    roomId: string,
    userId: string,
  ): Promise<RoomMembership | null> {
    const [member] = await this.db
      .select({
        id: roomMembers.id,
        roomId: roomMembers.roomId,
        userId: roomMembers.userId,
        role: roomMembers.role,
        status: roomMembers.status,
        permissions: roomMembers.permissions,
      })
      .from(roomMembers)
      .where(
        and(
          eq(roomMembers.roomId, roomId),
          eq(roomMembers.userId, userId),
          eq(roomMembers.status, 'ACTIVE'),
        ),
      )
      .limit(1);

    return member ?? null;
  }
}
