import {
  ConflictException,
  Injectable,
  NotFoundException,
} from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { and, asc, desc, eq, sql } from 'drizzle-orm';
import type { CursorPage } from '../../common/dto/cursor-page.dto.js';
import type { RoomMembership } from '../../common/guards/access.types.js';
import type { RoomMembershipReader } from '../../common/guards/room-membership-reader.js';
import { decodeCursor, encodeCursor } from '../../common/utils/cursor.js';
import type { Database, Transaction } from '../../database/database.types.js';
import type { Permission } from '../../database/schema/enums.js';
import { users } from '../../database/schema/identity.js';
import {
  permissionLogs,
  roomMembers,
  rooms,
} from '../../database/schema/rooms.js';
import { ownershipTransfers } from '../../database/schema/stays.js';
import { lockOwnedRoom } from '../rooms/room-lock.js';
import type {
  PermissionLogResponseDto,
  PermissionLogsQueryDto,
} from './members.dto.js';

const logCreatedAt = sql<string>`to_char(${permissionLogs.createdAt} at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"')`;

// The database requires bytewise canonical order for the log's ASCII keys.
const byKey = (a: string, b: string) => (a < b ? -1 : a > b ? 1 : 0);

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

  listActiveMembers(roomId: string) {
    return this.db
      .select({
        id: roomMembers.id,
        userId: roomMembers.userId,
        displayName: users.displayName,
        avatarUrl: users.avatarUrl,
        role: roomMembers.role,
        permissions: roomMembers.permissions,
        joinedAt: roomMembers.joinedAt,
      })
      .from(roomMembers)
      .innerJoin(users, eq(users.id, roomMembers.userId))
      .where(
        and(eq(roomMembers.roomId, roomId), eq(roomMembers.status, 'ACTIVE')),
      )
      .orderBy(
        asc(roomMembers.role),
        asc(roomMembers.joinedAt),
        asc(roomMembers.id),
      );
  }

  updatePermissions(
    actor: RoomMembership,
    memberId: string,
    permissions: Permission[],
  ) {
    return this.db.transaction(async (tx) => {
      const target = await this.lockManagedMember(tx, actor, memberId);
      const before = target.permissions.toSorted(byKey);
      const after = permissions.toSorted(byKey);
      if (
        before.length === after.length &&
        before.every((permission, i) => permission === after[i])
      ) {
        return target;
      }

      const [updated] = await tx
        .update(roomMembers)
        .set({ permissions: after })
        .where(eq(roomMembers.id, target.id))
        .returning();
      await tx.insert(permissionLogs).values({
        roomId: actor.roomId,
        memberId: target.id,
        changedByMemberId: actor.id,
        before,
        after,
        createdAt: sql`clock_timestamp()`,
      });
      return updated;
    });
  }

  async remove(actor: RoomMembership, memberId: string): Promise<void> {
    await this.db.transaction(async (tx) => {
      const target = await this.lockManagedMember(tx, actor, memberId);
      await tx
        .update(roomMembers)
        .set({ status: 'REMOVED', leftAt: sql`clock_timestamp()` })
        .where(eq(roomMembers.id, target.id));
    });
  }

  transferOwner(actor: RoomMembership, memberId: string) {
    return this.db.transaction(async (tx) => {
      const successor = await this.lockManagedMember(tx, actor, memberId);
      // The unique active-owner index is immediate, while the owner FK is deferred.
      await tx
        .update(roomMembers)
        .set({ role: 'MEMBER' })
        .where(eq(roomMembers.id, actor.id));
      await tx
        .update(roomMembers)
        .set({ role: 'OWNER' })
        .where(eq(roomMembers.id, successor.id));
      await tx
        .update(rooms)
        .set({ ownerMemberId: successor.id })
        .where(eq(rooms.id, actor.roomId));
      await tx.insert(ownershipTransfers).values({
        roomId: actor.roomId,
        fromMemberId: actor.id,
        toMemberId: successor.id,
        initiatedByMemberId: actor.id,
        reason: 'MANUAL',
        createdAt: sql`clock_timestamp()`,
      });
      return { ownerMemberId: successor.id };
    });
  }

  async permissionHistory(
    roomId: string,
    query: PermissionLogsQueryDto,
  ): Promise<CursorPage<PermissionLogResponseDto>> {
    const cursor = query.cursor ? decodeCursor(query.cursor) : undefined;
    const rows = await this.db
      .select({
        id: permissionLogs.id,
        memberId: permissionLogs.memberId,
        changedByMemberId: permissionLogs.changedByMemberId,
        changedByDisplayName: users.displayName,
        before: permissionLogs.before,
        after: permissionLogs.after,
        createdAt: permissionLogs.createdAt,
        createdAtText: logCreatedAt,
      })
      .from(permissionLogs)
      .innerJoin(
        roomMembers,
        eq(roomMembers.id, permissionLogs.changedByMemberId),
      )
      .innerJoin(users, eq(users.id, roomMembers.userId))
      .where(
        and(
          eq(permissionLogs.roomId, roomId),
          query.memberId
            ? eq(permissionLogs.memberId, query.memberId)
            : undefined,
          cursor
            ? sql`(${permissionLogs.createdAt}, ${permissionLogs.id}) < (${cursor.createdAt}::timestamptz, ${cursor.id}::uuid)`
            : undefined,
        ),
      )
      .orderBy(desc(permissionLogs.createdAt), desc(permissionLogs.id))
      .limit(query.limit + 1);
    const page = rows.slice(0, query.limit);
    const last = page.at(-1);
    return {
      items: page.map(({ createdAtText: _cursor, ...log }) => log),
      nextCursor:
        rows.length > query.limit && last
          ? encodeCursor({ createdAt: last.createdAtText, id: last.id })
          : null,
    };
  }

  private async lockManagedMember(
    tx: Transaction,
    actor: RoomMembership,
    memberId: string,
  ) {
    await lockOwnedRoom(tx, actor);
    const [target] = await tx
      .select()
      .from(roomMembers)
      .where(
        and(
          eq(roomMembers.roomId, actor.roomId),
          eq(roomMembers.id, memberId),
          eq(roomMembers.status, 'ACTIVE'),
        ),
      )
      .for('update');
    if (!target) throw new NotFoundException('Active room member not found');
    if (target.role === 'OWNER')
      throw new ConflictException('Cannot change the room owner');
    return target;
  }
}
