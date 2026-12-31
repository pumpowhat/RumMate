import {
  ConflictException,
  Inject,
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
import { permissionLogs, roomMembers } from '../../database/schema/rooms.js';
import { FileUrlSigner } from '../files/file-url-signer.js';
import { NotificationsService } from '../notifications/notifications.service.js';
import { lockOwnedRoom } from '../rooms/room-lock.js';
import { departMember, requireSettled, type Departure } from './departure.js';
import type {
  PermissionLogResponseDto,
  PermissionLogsQueryDto,
} from './members.dto.js';
import {
  byKey,
  otherActiveMembers,
  setPermissions,
  transferOwnership,
  type MovedReview,
} from './ownership.js';

const logCreatedAt = sql<string>`to_char(${permissionLogs.createdAt} at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"')`;

@Injectable()
export class MembersService implements RoomMembershipReader {
  private readonly eventChangeListeners: Array<
    (event: { roomId: string; eventId: string }) => void
  > = [];

  private readonly departureListeners: Array<(roomId: string) => void> = [];

  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(FileUrlSigner) private readonly fileUrls: FileUrlSigner,
    @Inject(NotificationsService)
    private readonly notifications: NotificationsService,
  ) {}

  /** Lets the events module publish `event:changed` when a member leaves or is removed. */
  onEventChanged(
    listener: (event: { roomId: string; eventId: string }) => void,
  ) {
    this.eventChangeListeners.push(listener);
  }

  /** Lets the deposits module publish `deposit:changed` when a member leaves or is removed. */
  onDeparture(listener: (roomId: string) => void) {
    this.departureListeners.push(listener);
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
      return setPermissions(tx, {
        roomId: actor.roomId,
        memberId: target.id,
        changedByMemberId: actor.id,
        before,
        after,
      });
    });
  }

  async remove(actor: RoomMembership, memberId: string): Promise<void> {
    const departure = await this.db.transaction(async (tx) => {
      const target = await this.lockManagedMember(tx, actor, memberId);
      await requireSettled(tx, target.id);
      return departMember(tx, actor.roomId, target.id, 'REMOVED');
    });
    await this.announceDeparture(actor.roomId, actor.id, departure);
  }

  /** Tells the people who have to take over from someone who left. Call it after the commit. */
  async announceDeparture(
    roomId: string,
    ownerMemberId: string,
    { eventIds, pausedCharges, unassignedIssues, movedReview }: Departure,
  ): Promise<void> {
    for (const listener of this.departureListeners) listener(roomId);
    for (const eventId of eventIds) {
      for (const listener of this.eventChangeListeners) {
        listener({ roomId, eventId });
      }
    }
    for (const { id, name } of pausedCharges) {
      await this.notifications.notifyMembers([ownerMemberId], {
        roomId,
        type: 'charge.paused',
        title: `Đã tạm dừng: ${name}`,
        body: 'Người trả hoặc người chia đã rời phòng. Sửa lại rồi bật lại.',
        data: { chargeId: id },
      });
    }
    for (const issue of unassignedIssues) {
      await this.notifications.notifyMembers(issue.managerIds, {
        roomId,
        type: 'issue.unassigned',
        title: `Cần giao lại sự cố: ${issue.title}`,
        body: `${issue.assigneeName} đã rời phòng nên sự cố ở ${issue.location} chưa có người xử lý.`,
        data: { issueId: issue.id },
      });
    }
    await this.announceMovedReview(roomId, movedReview);
  }

  /** Tells the new successor that the owner's leave request now waits for them. */
  async announceMovedReview(
    roomId: string,
    moved: MovedReview | null,
  ): Promise<void> {
    if (!moved?.reviewerMemberId) return;
    await this.notifications.notifyMembers([moved.reviewerMemberId], {
      roomId,
      type: 'leave.requested',
      title: 'Bạn là người kế nhiệm chủ phòng',
      body: `${moved.requesterName} muốn rời phòng. Duyệt để trở thành chủ phòng.`,
      data: { leaveRequestId: moved.leaveRequestId },
    });
  }

  transferOwner(actor: RoomMembership, memberId: string) {
    return this.db.transaction(async (tx) => {
      const successor = await this.lockManagedMember(tx, actor, memberId);
      const others = await otherActiveMembers(tx, actor.roomId, actor.id);
      if (!others.find((other) => other.memberId === successor.id)?.canSignIn) {
        throw new ConflictException('This member’s account is locked');
      }
      await transferOwnership(tx, actor.roomId, actor.id, successor.id, {
        reason: 'MANUAL',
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
