import {
  ConflictException,
  Inject,
  Injectable,
  NotFoundException,
} from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { and, asc, desc, eq, or, sql } from 'drizzle-orm';
import type { CursorPage } from '../../common/dto/cursor-page.dto.js';
import type { RoomMembership } from '../../common/guards/access.types.js';
import type { RoomMembershipReader } from '../../common/guards/room-membership-reader.js';
import { decodeCursor, encodeCursor } from '../../common/utils/cursor.js';
import type { Database, Transaction } from '../../database/database.types.js';
import { PERMISSIONS, type Permission } from '../../database/schema/enums.js';
import {
  fundTxns,
  memberBalances,
  payments,
} from '../../database/schema/finance.js';
import { users } from '../../database/schema/identity.js';
import {
  permissionLogs,
  roomMembers,
  rooms,
} from '../../database/schema/rooms.js';
import {
  absences,
  leaveRequests,
  ownershipTransfers,
} from '../../database/schema/stays.js';
import { leaveRotations } from '../chores/rotation-turns.js';
import { leaveEvents } from '../events/leave-events.js';
import { FileUrlSigner } from '../files/file-url-signer.js';
import { leaveIssues } from '../issues/leave-issues.js';
import { NotificationsService } from '../notifications/notifications.service.js';
import { leaveCharges } from '../recurring-charges/leave-charges.js';
import { lockOwnedRoom } from '../rooms/room-lock.js';
import { leaveShopping } from '../shopping/leave-shopping.js';
import type {
  PermissionLogResponseDto,
  PermissionLogsQueryDto,
} from './members.dto.js';

const logCreatedAt = sql<string>`to_char(${permissionLogs.createdAt} at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"')`;

// The database requires bytewise canonical order for the log's ASCII keys.
const byKey = (a: string, b: string) => (a < b ? -1 : a > b ? 1 : 0);

/** A plain member's permissions, as the `room_members.permissions` column default. */
const MEMBER_PERMISSIONS: Permission[] = ['expense.create'];

@Injectable()
export class MembersService implements RoomMembershipReader {
  private readonly eventChangeListeners: Array<
    (event: { roomId: string; eventId: string }) => void
  > = [];

  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(FileUrlSigner) private readonly fileUrls: FileUrlSigner,
    @Inject(NotificationsService)
    private readonly notifications: NotificationsService,
  ) {}

  /** Lets the events module publish `event:changed` when a member is removed. */
  onEventChanged(
    listener: (event: { roomId: string; eventId: string }) => void,
  ) {
    this.eventChangeListeners.push(listener);
  }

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

  async listActiveMembers(roomId: string) {
    const rows = await this.db
      .select({
        id: roomMembers.id,
        userId: roomMembers.userId,
        displayName: users.displayName,
        avatarUrl: users.avatarUrl,
        avatarFileId: users.avatarFileId,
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
    return rows.map(({ avatarFileId, avatarUrl, ...member }) => ({
      ...member,
      avatarUrl: this.fileUrls.resolveAvatarUrl(avatarFileId, avatarUrl),
    }));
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
        // Same order as a real change returns.
        return { ...target, permissions: before };
      }
      return this.setPermissions(tx, actor, target.id, before, after);
    });
  }

  private async changePermissions(
    tx: Transaction,
    actor: RoomMembership,
    memberId: string,
    current: string[],
    next: string[],
  ) {
    const before = current.toSorted(byKey);
    const after = next.toSorted(byKey);
    if (before.join() === after.join()) return;
    await this.setPermissions(tx, actor, memberId, before, after);
  }

  /** Stores [after] (sorted) and logs the change; the caller holds the room lock. */
  private async setPermissions(
    tx: Transaction,
    actor: RoomMembership,
    memberId: string,
    before: string[],
    after: string[],
  ) {
    const [updated] = await tx
      .update(roomMembers)
      .set({ permissions: after })
      .where(eq(roomMembers.id, memberId))
      .returning();
    await tx.insert(permissionLogs).values({
      roomId: actor.roomId,
      memberId,
      changedByMemberId: actor.id,
      before,
      after,
      createdAt: sql`clock_timestamp()`,
    });
    return updated;
  }

  async remove(actor: RoomMembership, memberId: string): Promise<void> {
    const { paused, unassigned, leftEventIds } = await this.db.transaction(
      async (tx) => {
      const target = await this.lockManagedMember(tx, actor, memberId);
      // Same money rules as leaving (F6): nobody is removed while owing or being owed.
      const [balance] = await tx
        .select({ net: memberBalances.net })
        .from(memberBalances)
        .where(eq(memberBalances.memberId, target.id))
        .for('update');
      if (balance && balance.net !== 0) {
        throw new ConflictException('Member must settle their balance first');
      }
      const pendingPayments = await tx.$count(
        payments,
        and(
          eq(payments.status, 'PENDING'),
          or(
            eq(payments.fromMemberId, target.id),
            eq(payments.toMemberId, target.id),
          ),
        ),
      );
      if (pendingPayments > 0) {
        throw new ConflictException('Member has pending payments');
      }
      const pendingContributions = await tx.$count(
        fundTxns,
        and(eq(fundTxns.memberId, target.id), eq(fundTxns.status, 'PENDING')),
      );
      if (pendingContributions > 0) {
        throw new ConflictException('Member has pending fund contributions');
      }

      const now = sql`clock_timestamp()`;
      // Their open requests would otherwise wait in the owner's queues for someone no longer here.
      await tx
        .update(absences)
        .set({ status: 'CANCELLED', resolvedAt: now })
        .where(
          and(eq(absences.memberId, target.id), eq(absences.status, 'PENDING')),
        );
      await tx
        .update(leaveRequests)
        .set({ status: 'CANCELLED', resolvedAt: now })
        .where(
          and(
            eq(leaveRequests.memberId, target.id),
            eq(leaveRequests.status, 'PENDING'),
          ),
        );
      await tx
        .update(roomMembers)
        .set({ status: 'REMOVED', leftAt: now })
        .where(eq(roomMembers.id, target.id));
      await leaveRotations(tx, target.id);
      await leaveShopping(tx, actor.roomId, target.id);
      const leftEventIds = await leaveEvents(tx, actor.roomId, target.id);
      return {
        paused: await leaveCharges(tx, actor.roomId, target.id),
        unassigned: await leaveIssues(tx, actor.roomId, target.id),
        leftEventIds,
      };
    });
    for (const eventId of leftEventIds) {
      for (const listener of this.eventChangeListeners) {
        listener({ roomId: actor.roomId, eventId });
      }
    }
    for (const { id, name } of paused) {
      // Only the owner removes members, and they have to fix these charges.
      await this.notifications.notifyMembers([actor.id], {
        roomId: actor.roomId,
        type: 'charge.paused',
        title: `Đã tạm dừng: ${name}`,
        body: 'Người trả hoặc người chia đã rời phòng. Sửa lại rồi bật lại.',
        data: { chargeId: id },
      });
    }
    for (const issue of unassigned) {
      await this.notifications.notifyMembers(issue.managerIds, {
        roomId: actor.roomId,
        type: 'issue.unassigned',
        title: `Cần giao lại sự cố: ${issue.title}`,
        body: `${issue.assigneeName} đã rời phòng nên sự cố ở ${issue.location} chưa có người xử lý.`,
        data: { issueId: issue.id },
      });
    }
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
      // Permissions follow the role, like a new room's owner and a new member, and both changes are logged.
      const [former] = await tx
        .select({ permissions: roomMembers.permissions })
        .from(roomMembers)
        .where(eq(roomMembers.id, actor.id));
      await this.changePermissions(
        tx,
        actor,
        actor.id,
        former.permissions,
        MEMBER_PERMISSIONS,
      );
      await this.changePermissions(
        tx,
        actor,
        successor.id,
        successor.permissions,
        [...PERMISSIONS],
      );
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
