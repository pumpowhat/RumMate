import {
  ConflictException,
  Inject,
  Injectable,
  NotFoundException,
} from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { and, asc, desc, eq, ilike, isNull, or, sql } from 'drizzle-orm';
import type { CursorPage } from '../../common/dto/cursor-page.dto.js';
import type { AccessUser } from '../../common/guards/access.types.js';
import { decodeCursor, encodeCursor } from '../../common/utils/cursor.js';
import type { Database, Transaction } from '../../database/database.types.js';
import {
  auditLogs,
  contentReports,
  deviceTokens,
  expenses,
  fundTxns,
  payments,
  refreshTokens,
  roomMembers,
  rooms,
  users,
} from '../../database/schema/index.js';
import { ChatGateway } from '../chat/chat.gateway.js';
import { ChatService } from '../chat/chat.service.js';
import { FileUrlSigner } from '../files/file-url-signer.js';
import { MembersService } from '../members/members.service.js';
import {
  otherActiveMembers,
  pickSuccessor,
  replaceSuccessor,
  transferOwnership,
  type MovedReview,
} from '../members/ownership.js';
import { NotificationsService } from '../notifications/notifications.service.js';
import type {
  AdminStatsDto,
  AdminUserDto,
  ListUsersQueryDto,
} from './admin.dto.js';

/** What a lock changed in one room, to announce after the commit. */
interface AffectedRoom {
  roomId: string;
  newOwner: { memberId: string; text: string; messageId: string } | null;
  movedReview: MovedReview | null;
}

export interface AccountLock {
  userId: string;
  rooms: AffectedRoom[];
}

/** Accounts and system-wide numbers for administrators (F25). */
@Injectable()
export class AdminUsersService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(ChatService) private readonly chat: ChatService,
    @Inject(ChatGateway) private readonly events: ChatGateway,
    @Inject(MembersService) private readonly members: MembersService,
    @Inject(NotificationsService)
    private readonly notifications: NotificationsService,
    @Inject(FileUrlSigner) private readonly fileUrls: FileUrlSigner,
  ) {}

  async stats(): Promise<AdminStatsDto> {
    const count = sql<number>`count(*)::int`;
    const countIf = (condition: ReturnType<typeof sql>) =>
      sql<number>`(count(*) filter (where ${condition}))::int`;
    const [[people], [places], [spent], [paid], [fund], [open]] =
      await Promise.all([
        this.db
          .select({
            users: count,
            lockedUsers: countIf(sql`${users.status} = 'LOCKED'`),
            newUsers: countIf(
              sql`${users.createdAt} > now() - interval '30 days'`,
            ),
          })
          .from(users),
        this.db
          .select({
            activeRooms: countIf(sql`${rooms.status} = 'ACTIVE'`),
            archivedRooms: countIf(sql`${rooms.status} = 'ARCHIVED'`),
          })
          .from(rooms),
        this.db
          .select({ expenses: count })
          .from(expenses)
          .where(isNull(expenses.deletedAt)),
        this.db
          .select({ payments: count })
          .from(payments)
          .where(eq(payments.status, 'CONFIRMED')),
        this.db
          .select({ fundTransactions: count })
          .from(fundTxns)
          .where(eq(fundTxns.status, 'CONFIRMED')),
        this.db
          .select({ openReports: count })
          .from(contentReports)
          .where(eq(contentReports.status, 'OPEN')),
      ]);
    return { ...people, ...places, ...spent, ...paid, ...fund, ...open };
  }

  async list(query: ListUsersQueryDto): Promise<CursorPage<AdminUserDto>> {
    const after = query.cursor ? decodeCursor(query.cursor) : null;
    // `%`, `_` and `\` are searched as plain characters.
    const pattern = query.q
      ? `%${query.q.replaceAll(/[\\%_]/g, String.raw`\$&`)}%`
      : null;
    const rows = await this.select()
      .where(
        and(
          pattern
            ? or(ilike(users.displayName, pattern), ilike(users.email, pattern))
            : undefined,
          query.status ? eq(users.status, query.status) : undefined,
          after
            ? sql`(${users.createdAt}, ${users.id}) < (${after.createdAt}::timestamptz, ${after.id}::uuid)`
            : undefined,
        ),
      )
      .orderBy(desc(users.createdAt), desc(users.id))
      .limit(query.limit + 1);
    const page = rows.slice(0, query.limit);
    const last = page.at(-1);
    return {
      items: page.map((row) => this.toDto(row)),
      nextCursor:
        rows.length > query.limit && last
          ? encodeCursor({
              createdAt: last.createdAt.toISOString(),
              id: last.id,
            })
          : null,
    };
  }

  async lock(
    admin: AccessUser,
    userId: string,
    reason?: string,
  ): Promise<AdminUserDto> {
    const lock = await this.db.transaction((tx) =>
      this.lockAccount(tx, admin, userId.toLowerCase(), {
        reason: reason || null,
      }),
    );
    if (lock) await this.announce(lock);
    return this.get(userId);
  }

  /** Lets the user sign in again. Rooms that moved to someone else stay there. */
  async unlock(admin: AccessUser, userId: string): Promise<AdminUserDto> {
    await this.db.transaction(async (tx) => {
      const [unlocked] = await tx
        .update(users)
        .set({ status: 'ACTIVE' })
        .where(and(eq(users.id, userId), eq(users.status, 'LOCKED')))
        .returning({ id: users.id });
      if (unlocked) {
        await tx.insert(auditLogs).values({
          actorUserId: admin.sub,
          entityType: 'user',
          entityId: unlocked.id,
          action: 'user.unlocked',
        });
      }
    });
    return this.get(userId);
  }

  /**
   * Locks an account in the caller's transaction (README §7.7): ends its
   * sessions, moves the rooms it owns to the longest-staying member who can
   * take over, and moves leave requests that waited for it. A room where
   * nobody else can take over keeps its owner, so an unlock restores it.
   * Null when the account was locked already.
   */
  async lockAccount(
    tx: Transaction,
    admin: AccessUser,
    userId: string,
    data: Record<string, string | null>,
  ): Promise<AccountLock | null> {
    // Rooms first and in a fixed order, like every flow that changes members.
    const memberships = await tx
      .select({
        roomId: rooms.id,
        memberId: roomMembers.id,
        ownerMemberId: rooms.ownerMemberId,
      })
      .from(roomMembers)
      .innerJoin(rooms, eq(rooms.id, roomMembers.roomId))
      .where(
        and(
          eq(roomMembers.userId, userId),
          eq(roomMembers.status, 'ACTIVE'),
          eq(rooms.status, 'ACTIVE'),
        ),
      )
      .orderBy(asc(rooms.id))
      .for('update', { of: rooms });
    const [user] = await tx
      .select({
        displayName: users.displayName,
        systemRole: users.systemRole,
        status: users.status,
      })
      .from(users)
      .where(eq(users.id, userId))
      .for('no key update');
    if (!user) throw new NotFoundException('User not found');
    if (user.systemRole === 'ADMIN') {
      throw new ConflictException('Admin accounts cannot be locked');
    }
    if (user.status === 'LOCKED') return null;

    await tx
      .update(users)
      .set({ status: 'LOCKED' })
      .where(eq(users.id, userId));
    await tx
      .update(refreshTokens)
      .set({
        revokeReason: 'ACCOUNT_LOCKED',
        revokedAt: sql`greatest(${refreshTokens.issuedAt}, clock_timestamp())`,
      })
      .where(
        and(eq(refreshTokens.userId, userId), isNull(refreshTokens.revokedAt)),
      );
    // Signing in registers the phone again.
    await tx.delete(deviceTokens).where(eq(deviceTokens.userId, userId));
    await tx.insert(auditLogs).values({
      actorUserId: admin.sub,
      entityType: 'user',
      entityId: userId,
      action: 'user.locked',
      data,
    });

    const affected: AffectedRoom[] = [];
    for (const { roomId, memberId, ownerMemberId } of memberships) {
      let newOwner: AffectedRoom['newOwner'] = null;
      const next =
        ownerMemberId === memberId
          ? pickSuccessor(await otherActiveMembers(tx, roomId, memberId))
          : undefined;
      if (next) {
        await transferOwnership(tx, roomId, memberId, next.memberId, {
          reason: 'ACCOUNT_LOCKED',
        });
        // The transfer itself has no initiator, so the admin is recorded here.
        await tx.insert(auditLogs).values({
          roomId,
          actorUserId: admin.sub,
          entityType: 'room',
          entityId: roomId,
          action: 'room.owner_changed',
          data: { fromMemberId: memberId, toMemberId: next.memberId },
        });
        const text = `Tài khoản của ${user.displayName} đã bị khóa. ${next.displayName} là chủ phòng mới.`;
        newOwner = {
          memberId: next.memberId,
          text,
          messageId: await this.chat.insertSystemMessage(tx, roomId, text),
        };
      }
      const movedReview = await replaceSuccessor(tx, roomId, memberId);
      if (newOwner || movedReview) {
        affected.push({ roomId, newOwner, movedReview });
      }
    }
    return { userId, rooms: affected };
  }

  /** Cuts the locked user off and tells their rooms. Call it after the commit. */
  async announce({ userId, rooms: affected }: AccountLock): Promise<void> {
    this.events.disconnectUser(userId);
    for (const { roomId, newOwner, movedReview } of affected) {
      if (newOwner) {
        await this.chat.publishSystemMessage(roomId, newOwner.messageId);
        await this.notifications.notifyRoom({
          roomId,
          type: 'room.owner_changed',
          title: 'Phòng có chủ phòng mới',
          body: newOwner.text,
          data: { memberId: newOwner.memberId },
          actorUserId: userId,
        });
      }
      await this.members.announceMovedReview(roomId, movedReview);
    }
  }

  private async get(userId: string): Promise<AdminUserDto> {
    const [user] = await this.select().where(eq(users.id, userId));
    if (!user) throw new NotFoundException('User not found');
    return this.toDto(user);
  }

  private select() {
    return this.db
      .select({
        id: users.id,
        email: users.email,
        displayName: users.displayName,
        avatarUrl: users.avatarUrl,
        avatarFileId: users.avatarFileId,
        systemRole: users.systemRole,
        status: users.status,
        createdAt: users.createdAt,
        roomCount: this.db.$count(
          roomMembers,
          and(
            eq(roomMembers.userId, users.id),
            eq(roomMembers.status, 'ACTIVE'),
          ),
        ),
      })
      .from(users)
      .$dynamic();
  }

  private toDto({
    avatarFileId,
    avatarUrl,
    ...user
  }: AdminUserDto & { avatarFileId: string | null }): AdminUserDto {
    return {
      ...user,
      avatarUrl: this.fileUrls.resolveAvatarUrl(avatarFileId, avatarUrl),
    };
  }
}
