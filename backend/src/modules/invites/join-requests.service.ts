import {
  ConflictException,
  ForbiddenException,
  Inject,
  Injectable,
  NotFoundException,
} from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { and, desc, eq, gt, sql } from 'drizzle-orm';
import type { CursorPage } from '../../common/dto/cursor-page.dto.js';
import {
  Permission,
  type RoomMembership,
} from '../../common/guards/access.types.js';
import { decodeCursor, encodeCursor } from '../../common/utils/cursor.js';
import type { Database, Transaction } from '../../database/database.types.js';
import { auditLogs } from '../../database/schema/admin.js';
import { memberBalances } from '../../database/schema/finance.js';
import { users } from '../../database/schema/identity.js';
import {
  invites,
  joinRequests,
  roomMembers,
  rooms,
} from '../../database/schema/rooms.js';
import { ChatGateway } from '../chat/chat.gateway.js';
import { requestDefaultDeposit } from '../deposits/deposit-requests.js';
import { formatVnd } from '../notifications/format.js';
import { NotificationsService } from '../notifications/notifications.service.js';
import {
  hasInviteUses,
  inviteUnavailable,
  isLiveInvite,
  joinRequestFields,
  lockRoom,
  requireApprover,
  requireNonMember,
  requireRoomCapacity,
} from './invite-queries.js';
import type {
  JoinRequestResponseDto,
  ListJoinRequestsQueryDto,
  PendingJoinRequestDto,
  SubmitJoinRequestDto,
} from './invites.dto.js';

const requestedAtText = sql<string>`to_char(${joinRequests.requestedAt} at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"')`;

type ReviewDecision =
  { status: 'APPROVED' } | { status: 'REJECTED'; rejectReason: string };

@Injectable()
export class JoinRequestsService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(NotificationsService)
    private readonly notifications: NotificationsService,
    @Inject(ChatGateway) private readonly events: ChatGateway,
  ) {}

  async submit(
    userId: string,
    rawCode: string,
    source: SubmitJoinRequestDto['source'],
  ) {
    const code = rawCode.trim().toUpperCase();
    const [match] = await this.db
      .select({ id: invites.id, roomId: invites.roomId })
      .from(invites)
      .where(eq(invites.code, code));
    if (!match) throw new NotFoundException('Invite code not found');

    const { request, created } = await this.db.transaction(async (tx) => {
      // Match the lock order in invite refresh and room capacity updates.
      const room = await lockRoom(tx, match.roomId);
      if (room?.status !== 'ACTIVE') throw inviteUnavailable();
      const [invite] = await tx
        .select()
        .from(invites)
        .where(eq(invites.id, match.id))
        .for('update');
      const now = new Date();
      if (!invite || !isLiveInvite(invite, now)) throw inviteUnavailable();
      await requireNonMember(tx, room.id, userId);

      const [pending] = await tx
        .select(joinRequestFields)
        .from(joinRequests)
        .where(
          and(
            eq(joinRequests.roomId, room.id),
            eq(joinRequests.userId, userId),
            eq(joinRequests.status, 'PENDING'),
          ),
        )
        .for('update');
      if (pending && pending.expiresAt > now)
        return { request: pending, created: false };

      if (!(await hasInviteUses(tx, invite))) throw inviteUnavailable();
      await requireRoomCapacity(tx, room.id, room.maxMembers);
      if (pending) {
        await tx
          .update(joinRequests)
          .set({ status: 'EXPIRED', resolvedAt: now })
          .where(eq(joinRequests.id, pending.id));
        await this.audit(tx, pending, 'expired', null);
      }
      const [created] = await tx
        .insert(joinRequests)
        .values({
          roomId: room.id,
          userId,
          inviteId: invite.id,
          source,
          requestedAt: now,
        })
        .returning(joinRequestFields);
      await this.audit(tx, created, 'submitted', userId);
      return { request: created, created: true };
    });
    if (created) {
      const [requester] = await this.db
        .select({ name: users.displayName })
        .from(users)
        .where(eq(users.id, userId));
      await this.notifications.notifyApprovers(Permission.MemberApprove, {
        roomId: request.roomId,
        type: 'join.requested',
        title: 'Yêu cầu tham gia phòng',
        body: `${requester?.name ?? 'Một người'} muốn vào phòng`,
        data: { joinRequestId: request.id },
        actorUserId: userId,
      });
    }
    return request;
  }

  async list(
    roomId: string,
    query: ListJoinRequestsQueryDto,
  ): Promise<CursorPage<PendingJoinRequestDto>> {
    const cursor = query.cursor ? decodeCursor(query.cursor) : undefined;
    const rows = await this.db
      .select({
        ...joinRequestFields,
        requestedAtText,
        applicant: {
          id: users.id,
          displayName: users.displayName,
          email: users.email,
        },
      })
      .from(joinRequests)
      .innerJoin(users, eq(joinRequests.userId, users.id))
      .where(
        and(
          eq(joinRequests.roomId, roomId),
          eq(joinRequests.status, query.status ?? 'PENDING'),
          gt(joinRequests.expiresAt, new Date()),
          cursor
            ? sql`(${joinRequests.requestedAt}, ${joinRequests.id}) < (${cursor.createdAt}::timestamptz, ${cursor.id}::uuid)`
            : undefined,
        ),
      )
      .orderBy(desc(joinRequests.requestedAt), desc(joinRequests.id))
      .limit(query.limit + 1);
    const page = rows.slice(0, query.limit);
    const last = page.at(-1);
    return {
      items: page.map(({ requestedAtText: _cursor, ...request }) => request),
      nextCursor:
        rows.length > query.limit && last
          ? encodeCursor({ createdAt: last.requestedAtText, id: last.id })
          : null,
    };
  }

  approve(actor: RoomMembership, id: string) {
    return this.review(actor, id, { status: 'APPROVED' });
  }

  reject(actor: RoomMembership, id: string, rejectReason: string) {
    return this.review(actor, id, { status: 'REJECTED', rejectReason });
  }

  private async review(
    actor: RoomMembership,
    id: string,
    decision: ReviewDecision,
  ) {
    const { resolved, deposit } = await this.db.transaction(async (tx) => {
      const room = await lockRoom(tx, actor.roomId);
      if (room?.status !== 'ACTIVE') throw new ForbiddenException();
      await requireApprover(tx, actor);

      const [pending] = await tx
        .select(joinRequestFields)
        .from(joinRequests)
        .where(and(eq(joinRequests.roomId, room.id), eq(joinRequests.id, id)))
        .for('update');
      if (!pending) throw new NotFoundException('Join request not found');
      const now = new Date();
      if (pending.status !== 'PENDING' || pending.expiresAt <= now) {
        throw new ConflictException('Join request is no longer pending');
      }

      let deposit = 0;
      if (decision.status === 'APPROVED') {
        await requireNonMember(tx, room.id, pending.userId);
        await requireRoomCapacity(tx, room.id, room.maxMembers);
        const [member] = await tx
          .insert(roomMembers)
          .values({ roomId: room.id, userId: pending.userId })
          .returning({ id: roomMembers.id });
        await tx
          .insert(memberBalances)
          .values({ roomId: room.id, memberId: member.id, net: 0 });
        deposit = await requestDefaultDeposit(tx, room, member.id);
      }
      const [resolved] = await tx
        .update(joinRequests)
        .set({ ...decision, resolvedAt: now, reviewedByMemberId: actor.id })
        .where(eq(joinRequests.id, id))
        .returning(joinRequestFields);
      await this.audit(
        tx,
        resolved,
        decision.status === 'APPROVED' ? 'approved' : 'rejected',
        actor.userId,
      );
      return { resolved, deposit };
    });
    // The deposit list has one row per member, so it changes even without a default.
    if (decision.status === 'APPROVED')
      this.events.publish('deposit:changed', { roomId: resolved.roomId });
    const [room] = await this.db
      .select({ name: rooms.name })
      .from(rooms)
      .where(eq(rooms.id, resolved.roomId));
    const roomName = room?.name ?? '';
    await this.notifications.notifyUsers([resolved.userId], {
      roomId: resolved.roomId,
      data: { joinRequestId: resolved.id },
      ...(decision.status === 'APPROVED'
        ? {
            type: 'join.approved',
            title: 'Đã được vào phòng',
            body: `Bạn đã là thành viên phòng ${roomName}`,
          }
        : {
            type: 'join.rejected',
            title: 'Yêu cầu vào phòng bị từ chối',
            body: `Phòng ${roomName}: ${decision.rejectReason}`,
          }),
    });
    if (deposit > 0) {
      await this.notifications.notifyUsers([resolved.userId], {
        roomId: resolved.roomId,
        type: 'deposit.requested',
        title: 'Nộp tiền cọc phòng',
        body: `Phòng ${roomName} cần bạn nộp ${formatVnd(deposit)} tiền cọc. Chuyển cho chủ phòng rồi gửi ảnh minh chứng.`,
      });
    }
    return resolved;
  }

  private async audit(
    tx: Transaction,
    request: JoinRequestResponseDto,
    action: 'submitted' | 'expired' | 'approved' | 'rejected',
    actorUserId: string | null,
  ) {
    await tx.insert(auditLogs).values({
      roomId: request.roomId,
      actorUserId,
      entityType: 'join_request',
      entityId: request.id,
      action: `join_request.${action}`,
    });
  }
}
