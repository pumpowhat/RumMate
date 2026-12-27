import {
  ConflictException,
  ForbiddenException,
  Inject,
  Injectable,
  NotFoundException,
  UnprocessableEntityException,
} from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { and, asc, desc, eq, sql } from 'drizzle-orm';
import { alias } from 'drizzle-orm/pg-core';
import type { CursorPage } from '../../common/dto/cursor-page.dto.js';
import type { RoomMembership } from '../../common/guards/access.types.js';
import { decodeCursor, encodeCursor } from '../../common/utils/cursor.js';
import type { Database, Transaction } from '../../database/database.types.js';
import {
  files,
  fundTxns,
  roomFunds,
  roomMembers,
  rooms,
  users,
} from '../../database/schema/index.js';
import { ChatGateway } from '../chat/chat.gateway.js';
import { FileUrlSigner } from '../files/file-url-signer.js';
import { formatVnd } from '../notifications/format.js';
import {
  NotificationsService,
  type NotifyInput,
} from '../notifications/notifications.service.js';
import { currentLocalMonth } from '../stays/stay-days.js';
import type {
  CreateFundTransactionDto,
  FundDto,
  FundTransactionDto,
  ListFundTransactionsDto,
  UpdateFundDto,
} from './fund.dto.js';
import {
  canApproveFund,
  canManageFund,
  canReviewContribution,
  contributionStatus,
} from './fund.rules.js';

type Resolution = 'CONFIRMED' | 'REJECTED' | 'CANCELLED';

const contributor = alias(roomMembers, 'fund_member');
const contributorUser = alias(users, 'fund_member_user');
const recorder = alias(roomMembers, 'fund_recorder');
const recorderUser = alias(users, 'fund_recorder_user');
const reviewer = alias(roomMembers, 'fund_reviewer');
const reviewerUser = alias(users, 'fund_reviewer_user');

function selectTransactions(db: Database) {
  return db
    .select({
      id: fundTxns.id,
      kind: fundTxns.kind,
      status: fundTxns.status,
      amount: fundTxns.amount,
      periodMonth: fundTxns.periodMonth,
      reason: fundTxns.reason,
      fileId: fundTxns.fileId,
      createdAt: fundTxns.createdAt,
      resolvedAt: fundTxns.resolvedAt,
      memberId: fundTxns.memberId,
      memberName: contributorUser.displayName,
      memberAvatar: contributorUser.avatarUrl,
      memberAvatarFileId: contributorUser.avatarFileId,
      recorderId: fundTxns.recordedByMemberId,
      recorderName: recorderUser.displayName,
      recorderAvatar: recorderUser.avatarUrl,
      recorderAvatarFileId: recorderUser.avatarFileId,
      reviewerId: fundTxns.reviewedByMemberId,
      reviewerName: reviewerUser.displayName,
      reviewerAvatar: reviewerUser.avatarUrl,
      reviewerAvatarFileId: reviewerUser.avatarFileId,
    })
    .from(fundTxns)
    .innerJoin(contributor, eq(contributor.id, fundTxns.memberId))
    .innerJoin(contributorUser, eq(contributorUser.id, contributor.userId))
    .innerJoin(recorder, eq(recorder.id, fundTxns.recordedByMemberId))
    .innerJoin(recorderUser, eq(recorderUser.id, recorder.userId))
    .leftJoin(reviewer, eq(reviewer.id, fundTxns.reviewedByMemberId))
    .leftJoin(reviewerUser, eq(reviewerUser.id, reviewer.userId));
}

type TransactionRow = Awaited<ReturnType<typeof selectTransactions>>[number];

/**
 * F18 shared fund (README §6.2 `ROOM_FUND`, `FUND_TXN`): a pool of cash apart
 * from member balances. The fund balance moves only in the transaction that
 * confirms an entry, with the fund row locked.
 *
 * Every write locks the room, then the member, then the entry, then the fund:
 * the order room archiving and member removal use.
 */
@Injectable()
export class FundService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(ChatGateway) private readonly events: ChatGateway,
    @Inject(NotificationsService)
    private readonly notifications: NotificationsService,
    @Inject(FileUrlSigner) private readonly fileUrls: FileUrlSigner,
  ) {}

  async get(
    member: RoomMembership,
    month = currentLocalMonth(),
  ): Promise<FundDto> {
    const sumOf = (status: 'CONFIRMED' | 'PENDING') =>
      sql`coalesce(sum(${fundTxns.amount}) filter (where ${fundTxns.status} = ${status}), 0)`.mapWith(
        Number,
      );
    const [[fund], members, pendingCount] = await Promise.all([
      this.db
        .select({
          balance: roomFunds.balance,
          monthlyContribution: roomFunds.monthlyContribution,
        })
        .from(roomFunds)
        .where(eq(roomFunds.roomId, member.roomId)),
      this.db
        .select({
          memberId: roomMembers.id,
          role: roomMembers.role,
          permissions: roomMembers.permissions,
          displayName: users.displayName,
          avatarUrl: users.avatarUrl,
          avatarFileId: users.avatarFileId,
          contributed: sumOf('CONFIRMED'),
          pending: sumOf('PENDING'),
        })
        .from(roomMembers)
        .innerJoin(users, eq(users.id, roomMembers.userId))
        .leftJoin(
          fundTxns,
          and(
            eq(fundTxns.roomId, roomMembers.roomId),
            eq(fundTxns.memberId, roomMembers.id),
            eq(fundTxns.kind, 'CONTRIBUTE'),
            eq(fundTxns.periodMonth, `${month}-01`),
          ),
        )
        .where(
          and(
            eq(roomMembers.roomId, member.roomId),
            eq(roomMembers.status, 'ACTIVE'),
          ),
        )
        .groupBy(roomMembers.id, users.id)
        .orderBy(
          asc(roomMembers.role),
          asc(roomMembers.joinedAt),
          asc(roomMembers.id),
        ),
      this.db.$count(
        fundTxns,
        and(eq(fundTxns.roomId, member.roomId), eq(fundTxns.status, 'PENDING')),
      ),
    ]);
    const monthlyContribution = fund?.monthlyContribution ?? 0;
    return {
      balance: fund?.balance ?? 0,
      monthlyContribution,
      month,
      members: members.map(
        ({ role, permissions, avatarUrl, avatarFileId, ...row }) => ({
          ...row,
          avatarUrl: this.fileUrls.resolveAvatarUrl(avatarFileId, avatarUrl),
          managesFund: canManageFund({ role, permissions }),
          status: contributionStatus(
            monthlyContribution,
            row.contributed,
            row.pending,
          ),
        }),
      ),
      myMemberId: member.id,
      pendingCount,
      canManage: canManageFund(member),
      canApprove: canApproveFund(member),
    };
  }

  async update(member: RoomMembership, dto: UpdateFundDto): Promise<FundDto> {
    const changed = await this.db.transaction(async (tx) => {
      const actor = await lockActor(tx, member);
      if (!canManageFund(actor)) throw missingPermission();
      const fund = await lockFund(tx, member.roomId);
      if (fund.monthlyContribution === dto.monthlyContribution) return false;
      await tx
        .update(roomFunds)
        .set({
          monthlyContribution: dto.monthlyContribution,
          updatedAt: new Date(),
        })
        .where(eq(roomFunds.roomId, member.roomId));
      return true;
    });
    if (changed) {
      this.publish(member.roomId);
      await this.notifications.notifyRoom({
        roomId: member.roomId,
        type: 'fund.target',
        title: 'Mức góp quỹ thay đổi',
        body:
          dto.monthlyContribution > 0
            ? `Mỗi người góp ${formatVnd(dto.monthlyContribution)} mỗi tháng`
            : 'Phòng không còn đặt mức góp hằng tháng',
        actorUserId: member.userId,
      });
    }
    return this.get(member);
  }

  async list(
    member: RoomMembership,
    query: ListFundTransactionsDto,
  ): Promise<CursorPage<FundTransactionDto>> {
    const after = query.cursor ? decodeCursor(query.cursor) : null;
    const rows = await selectTransactions(this.db)
      .where(
        and(
          eq(fundTxns.roomId, member.roomId),
          query.kind ? eq(fundTxns.kind, query.kind) : undefined,
          query.status ? eq(fundTxns.status, query.status) : undefined,
          after
            ? sql`(${fundTxns.createdAt}, ${fundTxns.id}) < (${after.createdAt}::timestamptz, ${after.id}::uuid)`
            : undefined,
        ),
      )
      .orderBy(desc(fundTxns.createdAt), desc(fundTxns.id))
      .limit(query.limit + 1);
    const page = rows.slice(0, query.limit);
    const last = page.at(-1);
    return {
      items: page.map((row) => this.toDto(member, row)),
      nextCursor:
        rows.length > query.limit && last
          ? encodeCursor({
              createdAt: last.createdAt.toISOString(),
              id: last.id,
            })
          : null,
    };
  }

  async create(
    member: RoomMembership,
    dto: CreateFundTransactionDto,
  ): Promise<FundTransactionDto> {
    const id = await this.db.transaction(async (tx) => {
      const actor = await lockActor(tx, member);
      const manages = canManageFund(actor);
      const memberId = dto.memberId?.toLowerCase() ?? actor.id;
      if (!manages && (dto.kind === 'SPEND' || memberId !== actor.id)) {
        throw missingPermission();
      }
      if (memberId !== actor.id) {
        await requireActiveMember(tx, member.roomId, memberId);
      }
      const fileId = dto.fileId?.toLowerCase() ?? null;
      if (fileId) await requireRoomFile(tx, member.roomId, fileId);

      const fund = await lockFund(tx, member.roomId);
      if (manages) {
        await moveFund(
          tx,
          member.roomId,
          fund.balance,
          dto.kind === 'SPEND' ? -dto.amount : dto.amount,
        );
      }
      const [row] = await tx
        .insert(fundTxns)
        .values({
          roomId: member.roomId,
          memberId,
          recordedByMemberId: actor.id,
          kind: dto.kind,
          amount: dto.amount,
          periodMonth:
            dto.kind === 'CONTRIBUTE'
              ? `${dto.periodMonth ?? currentLocalMonth()}-01`
              : null,
          reason: dto.reason ?? null,
          fileId,
          // Entries queue on the fund lock, so stamp them once it is held.
          createdAt: sql`clock_timestamp()`,
          ...(manages
            ? {
                status: 'CONFIRMED' as const,
                reviewedByMemberId: actor.id,
                resolvedAt: sql`clock_timestamp()`,
              }
            : {}),
        })
        .returning({ id: fundTxns.id });
      return row.id;
    });
    return this.finish(member, id);
  }

  /**
   * Confirms or rejects someone's contribution, or cancels my own. Only
   * contributions are ever pending, so confirming always adds to the fund.
   */
  async resolve(
    member: RoomMembership,
    transactionId: string,
    status: Resolution,
  ): Promise<FundTransactionDto> {
    const id = transactionId.toLowerCase();
    await this.db.transaction(async (tx) => {
      const actor = await lockActor(tx, member);
      const [entry] = await tx
        .select({
          memberId: fundTxns.memberId,
          amount: fundTxns.amount,
          status: fundTxns.status,
        })
        .from(fundTxns)
        .where(and(eq(fundTxns.id, id), eq(fundTxns.roomId, member.roomId)))
        .for('update');
      if (!entry) throw new NotFoundException('Fund transaction not found');
      if (status === 'CANCELLED') {
        if (entry.memberId !== actor.id) {
          throw new ForbiddenException(
            'Only the contributor can cancel a contribution',
          );
        }
      } else if (!canReviewContribution(actor, entry.memberId)) {
        throw new ForbiddenException(
          'Another member with payment.approve must review this contribution',
        );
      }
      if (entry.status !== 'PENDING') {
        throw new ConflictException('Fund transaction already resolved');
      }
      if (status === 'CONFIRMED') {
        const fund = await lockFund(tx, member.roomId);
        await moveFund(tx, member.roomId, fund.balance, entry.amount);
      }
      await tx
        .update(fundTxns)
        .set({
          status,
          reviewedByMemberId: actor.id,
          resolvedAt: sql`clock_timestamp()`,
        })
        .where(eq(fundTxns.id, id));
    });
    return this.finish(member, id);
  }

  /** Reads an entry after its transaction and tells the room. */
  private async finish(
    member: RoomMembership,
    id: string,
  ): Promise<FundTransactionDto> {
    const [row] = await selectTransactions(this.db).where(eq(fundTxns.id, id));
    const entry = this.toDto(member, row);
    this.publish(member.roomId);
    await this.notify(member, entry);
    return entry;
  }

  private async notify(actor: RoomMembership, entry: FundTransactionDto) {
    const amount = formatVnd(entry.amount);
    const name = entry.member.displayName;
    const input = (
      event: string,
      title: string,
      body: string,
    ): NotifyInput => ({
      roomId: actor.roomId,
      type: `fund.${event}`,
      title,
      body,
      data: { fundTransactionId: entry.id },
      actorUserId: actor.userId,
    });

    if (entry.kind === 'SPEND') {
      return this.notifications.notifyRoom(
        input(
          'spent',
          'Chi từ quỹ chung',
          `${name} chi ${amount}: ${entry.reason}`,
        ),
      );
    }
    switch (entry.status) {
      case 'PENDING':
        return this.notifications.notifyApprovers(
          'payment.approve',
          input('pending', 'Xác nhận góp quỹ', `${name} báo đã góp ${amount}`),
        );
      case 'CANCELLED':
        return this.notifications.notifyApprovers(
          'payment.approve',
          input(
            'cancelled',
            'Góp quỹ đã bị huỷ',
            `${name} đã huỷ khoản góp ${amount}`,
          ),
        );
      case 'CONFIRMED':
        return this.notifications.notifyMembers(
          [entry.member.memberId],
          input(
            'confirmed',
            'Đã ghi nhận góp quỹ',
            `Khoản góp ${amount} của bạn đã vào quỹ chung`,
          ),
        );
      case 'REJECTED':
        return this.notifications.notifyMembers(
          [entry.member.memberId],
          input(
            'rejected',
            'Góp quỹ bị từ chối',
            `Khoản góp ${amount} của bạn chưa được xác nhận`,
          ),
        );
    }
  }

  private publish(roomId: string) {
    this.events.publish('fund:changed', { roomId });
  }

  private toDto(
    viewer: RoomMembership,
    row: TransactionRow,
  ): FundTransactionDto {
    const person = (
      memberId: string,
      displayName: string,
      avatarFileId: string | null,
      avatarUrl: string | null,
    ) => ({
      memberId,
      displayName,
      avatarUrl: this.fileUrls.resolveAvatarUrl(avatarFileId, avatarUrl),
    });
    const pending = row.status === 'PENDING';
    return {
      id: row.id,
      kind: row.kind,
      status: row.status,
      amount: row.amount,
      periodMonth: row.periodMonth?.slice(0, 7) ?? null,
      reason: row.reason,
      fileId: row.fileId,
      member: person(
        row.memberId,
        row.memberName,
        row.memberAvatarFileId,
        row.memberAvatar,
      ),
      recordedBy: person(
        row.recorderId,
        row.recorderName,
        row.recorderAvatarFileId,
        row.recorderAvatar,
      ),
      resolvedBy:
        row.reviewerId && row.reviewerName
          ? person(
              row.reviewerId,
              row.reviewerName,
              row.reviewerAvatarFileId,
              row.reviewerAvatar,
            )
          : null,
      createdAt: row.createdAt,
      resolvedAt: row.resolvedAt,
      canReview: pending && canReviewContribution(viewer, row.memberId),
      canCancel: pending && row.memberId === viewer.id,
    };
  }
}

const missingPermission = () =>
  new ForbiddenException('This needs the fund.manage permission');

function unprocessable(field: string, message: string) {
  return new UnprocessableEntityException({
    message,
    details: [{ field, message }],
  });
}

/**
 * The caller's current role and permissions, held until commit. The room lock
 * keeps the room from being archived with money coming in.
 */
async function lockActor(tx: Transaction, member: RoomMembership) {
  const [room] = await tx
    .select({ status: rooms.status })
    .from(rooms)
    .where(eq(rooms.id, member.roomId))
    .for('share');
  const [actor] = await tx
    .select({
      id: roomMembers.id,
      role: roomMembers.role,
      permissions: roomMembers.permissions,
    })
    .from(roomMembers)
    .where(
      and(
        eq(roomMembers.id, member.id),
        eq(roomMembers.roomId, member.roomId),
        eq(roomMembers.status, 'ACTIVE'),
      ),
    )
    .for('share');
  if (room?.status !== 'ACTIVE' || !actor) {
    throw new ForbiddenException('Active room membership is required');
  }
  return actor;
}

async function requireActiveMember(
  tx: Transaction,
  roomId: string,
  memberId: string,
) {
  const [row] = await tx
    .select({ id: roomMembers.id })
    .from(roomMembers)
    .where(
      and(
        eq(roomMembers.id, memberId),
        eq(roomMembers.roomId, roomId),
        eq(roomMembers.status, 'ACTIVE'),
      ),
    )
    .for('share');
  if (!row) {
    throw unprocessable(
      'memberId',
      'memberId must be an active member of this room',
    );
  }
}

async function requireRoomFile(tx: Transaction, roomId: string, id: string) {
  const [file] = await tx
    .select({ id: files.id })
    .from(files)
    .where(and(eq(files.id, id), eq(files.roomId, roomId)));
  if (!file) {
    throw unprocessable(
      'fileId',
      'fileId must be a file uploaded to this room',
    );
  }
}

/** Creates the fund on first use, then locks it. */
async function lockFund(tx: Transaction, roomId: string) {
  await tx.insert(roomFunds).values({ roomId }).onConflictDoNothing();
  const [fund] = await tx
    .select({
      balance: roomFunds.balance,
      monthlyContribution: roomFunds.monthlyContribution,
    })
    .from(roomFunds)
    .where(eq(roomFunds.roomId, roomId))
    .for('update');
  return fund;
}

/** Moves the balance; the caller holds the fund lock and read `balance` under it. */
async function moveFund(
  tx: Transaction,
  roomId: string,
  balance: number,
  delta: number,
) {
  if (balance + delta < 0) {
    throw new ConflictException('The fund does not have enough money');
  }
  await tx
    .update(roomFunds)
    .set({ balance: balance + delta, updatedAt: new Date() })
    .where(eq(roomFunds.roomId, roomId));
}
