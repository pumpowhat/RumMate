import {
  ConflictException,
  ForbiddenException,
  Inject,
  Injectable,
  NotFoundException,
  UnprocessableEntityException,
} from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import {
  and,
  asc,
  desc,
  eq,
  gte,
  inArray,
  isNull,
  lte,
  ne,
  or,
  sql,
} from 'drizzle-orm';
import { alias } from 'drizzle-orm/pg-core';
import type { RoomMembership } from '../../common/guards/access.types.js';
import type { Database, Transaction } from '../../database/database.types.js';
import {
  absences,
  assetLoans,
  assets,
  auditLogs,
  chores,
  fundTxns,
  leaveRequests,
  memberBalances,
  payments,
  recurringCharges,
  roomFunds,
  roomMembers,
  rooms,
  settlements,
  users,
} from '../../database/schema/index.js';
import { settleUp, type MemberNet } from '../balances/settle-up.js';
import { ChatGateway } from '../chat/chat.gateway.js';
import { ChatService } from '../chat/chat.service.js';
import { paidDepositOf } from '../deposits/deposit-requests.js';
import { FileUrlSigner } from '../files/file-url-signer.js';
import {
  countOpenLoans,
  departMember,
  openLoansOf,
  requireSettled,
} from '../members/departure.js';
import { MembersService } from '../members/members.service.js';
import {
  otherActiveMembers,
  transferOwnership,
  type Candidate,
} from '../members/ownership.js';
import { formatVnd } from '../notifications/format.js';
import { NotificationsService } from '../notifications/notifications.service.js';
import { currentLocalDate } from '../stays/stay-days.js';
import type {
  CreateLeaveRequestDto,
  LeavePreviewDto,
  LeaveRequestDto,
  LeaveStatus,
} from './leave.dto.js';
import {
  approvalBlockers,
  expectedNet,
  fundShare,
  reviewerOf,
  submitBlockers,
  type Dues,
} from './leave.rules.js';

type LeaveRequest = typeof leaveRequests.$inferSelect;
type Reader = Database | Transaction;

interface Person {
  memberId: string;
  displayName: string;
  avatarUrl: string | null;
}

const holder = alias(users, 'loan_holder');
const holderMember = alias(roomMembers, 'loan_holder_member');
const assetOwner = alias(users, 'loan_asset_owner');
const assetOwnerMember = alias(roomMembers, 'loan_asset_owner_member');

/**
 * Leaving a room (F6, README UC5). A member asks to leave once their money and
 * borrowed things are sorted out; the owner approves, or the successor when
 * the owner is the one leaving. The approval hands over everything they were
 * responsible for and stores the final settlement.
 */
@Injectable()
export class LeaveService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(MembersService) private readonly members: MembersService,
    @Inject(ChatService) private readonly chat: ChatService,
    @Inject(ChatGateway) private readonly events: ChatGateway,
    @Inject(NotificationsService)
    private readonly notifications: NotificationsService,
    @Inject(FileUrlSigner) private readonly fileUrls: FileUrlSigner,
  ) {}

  async preview(member: RoomMembership): Promise<LeavePreviewDto> {
    const { db } = this;
    const { id, roomId } = member;
    const isOwner = member.role === 'OWNER';
    const today = currentLocalDate();
    const [dues, others, nets, loans, own, openChores, charges, away] =
      await Promise.all([
        this.dues(db, id),
        otherActiveMembers(db, roomId, id),
        this.roomNets(db, roomId),
        db
          .select({
            loanId: assetLoans.id,
            assetName: assets.name,
            borrowerMemberId: assetLoans.borrowerMemberId,
            borrower: holder.displayName,
            owner: assetOwner.displayName,
          })
          .from(assetLoans)
          .innerJoin(assets, eq(assets.id, assetLoans.assetId))
          .innerJoin(
            holderMember,
            eq(holderMember.id, assetLoans.borrowerMemberId),
          )
          .innerJoin(holder, eq(holder.id, holderMember.userId))
          .leftJoin(
            assetOwnerMember,
            eq(assetOwnerMember.id, assets.ownerMemberId),
          )
          .leftJoin(assetOwner, eq(assetOwner.id, assetOwnerMember.userId))
          .where(openLoansOf(id))
          .orderBy(asc(assetLoans.dueOn), asc(assetLoans.id)),
        db
          .select({ name: assets.name })
          .from(assets)
          .where(and(eq(assets.ownerMemberId, id), isNull(assets.archivedAt)))
          .orderBy(asc(assets.name)),
        db.$count(
          chores,
          and(
            eq(chores.assigneeMemberId, id),
            eq(chores.status, 'TODO'),
            isNull(chores.deletedAt),
          ),
        ),
        db
          .select({ name: recurringCharges.name })
          .from(recurringCharges)
          .where(
            and(
              eq(recurringCharges.payerMemberId, id),
              eq(recurringCharges.status, 'ACTIVE'),
            ),
          )
          .orderBy(asc(recurringCharges.name)),
        db
          .select({ memberId: absences.memberId, until: absences.endDate })
          .from(absences)
          .where(
            and(
              eq(absences.roomId, roomId),
              eq(absences.status, 'APPROVED'),
              lte(absences.startDate, today),
              gte(absences.endDate, today),
            ),
          ),
      ]);

    const transfers = settleUp(nets).filter(
      (t) => t.fromMemberId === id || t.toMemberId === id,
    );
    const successors = isOwner ? others.filter((o) => o.canSignIn) : [];
    const people = await this.people([
      ...transfers.flatMap((t) => [t.fromMemberId, t.toMemberId]),
      ...successors.map((s) => s.memberId),
    ]);
    const awayUntil = new Map(away.map((a) => [a.memberId, a.until]));
    const [latest] = await db
      .select()
      .from(leaveRequests)
      .where(eq(leaveRequests.memberId, id))
      .orderBy(desc(leaveRequests.requestedAt), desc(leaveRequests.id))
      .limit(1);
    const shown =
      latest?.status === 'PENDING' || latest?.status === 'REJECTED'
        ? await this.toDto(member, latest)
        : null;

    return {
      isOwner,
      willArchive: others.length === 0,
      net: dues.net,
      expectedNet: expectedNet(dues),
      transfers: transfers.map((t) => ({
        from: people.get(t.fromMemberId)!,
        to: people.get(t.toMemberId)!,
        amount: t.amount,
      })),
      pendingPayments: dues.pendingPayments,
      pendingContributions: dues.pendingContributions,
      loans: loans.map(({ borrowerMemberId, borrower, owner, ...loan }) => {
        const borrowed = borrowerMemberId === id;
        return { ...loan, borrowed, otherName: borrowed ? owner : borrower };
      }),
      ownAssets: own.map((asset) => asset.name),
      openChores,
      pausedCharges: charges.map((charge) => charge.name),
      fundRefund: await this.refundFor(db, roomId, id, others.length === 0),
      paidDeposit: await paidDepositOf(db, id),
      successors: successors.map((s) => ({
        ...people.get(s.memberId)!,
        joinedAt: s.joinedAt,
        awayUntil: awayUntil.get(s.memberId) ?? null,
      })),
      blockers: [
        ...submitBlockers(dues),
        ...(isOwner && others.length > 0 && successors.length === 0
          ? (['NO_SUCCESSOR'] as const)
          : []),
      ],
      request: shown,
    };
  }

  /** The pending requests that wait for the caller's decision. */
  async listToReview(member: RoomMembership): Promise<LeaveRequestDto[]> {
    const rows = await this.db
      .select()
      .from(leaveRequests)
      .where(
        and(
          eq(leaveRequests.roomId, member.roomId),
          eq(leaveRequests.status, 'PENDING'),
        ),
      )
      .orderBy(asc(leaveRequests.requestedAt), asc(leaveRequests.id));
    const items = await Promise.all(rows.map((row) => this.toDto(member, row)));
    return items.filter((item) => item.canReview);
  }

  async submit(
    member: RoomMembership,
    dto: CreateLeaveRequestDto,
  ): Promise<LeaveRequestDto> {
    const request = await this.db.transaction(async (tx) => {
      const room = await this.lockRoom(tx, member);
      const pending = await tx.$count(
        leaveRequests,
        and(
          eq(leaveRequests.memberId, member.id),
          eq(leaveRequests.status, 'PENDING'),
        ),
      );
      if (pending > 0) {
        throw new ConflictException('You already asked to leave this room');
      }
      const others = await otherActiveMembers(tx, member.roomId, member.id);
      const successorMemberId = requireSuccessor(
        room.ownerMemberId === member.id,
        others,
        dto.successorMemberId?.toLowerCase(),
      );
      const blockers = submitBlockers(await this.dues(tx, member.id));
      if (blockers.includes('BALANCE')) {
        throw new ConflictException('Settle your balance first');
      }
      if (blockers.includes('LOANS')) {
        throw new ConflictException('Return or collect loaned assets first');
      }
      const [created] = await tx
        .insert(leaveRequests)
        .values({
          roomId: member.roomId,
          memberId: member.id,
          successorMemberId,
          note: dto.note || null,
          fundRefund: await this.refundFor(
            tx,
            member.roomId,
            member.id,
            others.length === 0,
          ),
          depositReturned:
            (await paidDepositOf(tx, member.id)) > 0
              ? (dto.depositReturned ?? null)
              : null,
          requestedAt: sql`clock_timestamp()`,
        })
        .returning();
      await this.audit(tx, member, created.id, 'submitted');
      return created;
    });

    this.publish(member.roomId, request.id, 'PENDING');
    const result = await this.toDto(member, request);
    if (result.reviewer && result.reviewer.memberId !== member.id) {
      const name = result.member.displayName;
      await this.notifications.notifyMembers([result.reviewer.memberId], {
        roomId: member.roomId,
        type: 'leave.requested',
        title: 'Yêu cầu rời phòng',
        body: result.successor
          ? `${name} muốn rời phòng và chọn bạn làm chủ phòng mới`
          : `${name} muốn rời phòng`,
        data: { leaveRequestId: request.id },
        actorUserId: member.userId,
      });
    }
    return result;
  }

  /** The requester changes their mind. */
  async cancel(
    member: RoomMembership,
    requestId: string,
  ): Promise<LeaveRequestDto> {
    const { request, reviewerMemberId } = await this.db.transaction(
      async (tx) => {
        const room = await this.lockRoom(tx, member);
        const pending = await this.lockPending(tx, member.roomId, requestId);
        if (pending.memberId !== member.id) {
          throw new ForbiddenException(
            'Only the requester can withdraw a leave request',
          );
        }
        const others = await otherActiveMembers(tx, member.roomId, member.id);
        const [cancelled] = await tx
          .update(leaveRequests)
          .set({ status: 'CANCELLED', resolvedAt: sql`clock_timestamp()` })
          .where(eq(leaveRequests.id, pending.id))
          .returning();
        await this.audit(tx, member, pending.id, 'cancelled');
        return {
          request: cancelled,
          reviewerMemberId: reviewerOf(pending, room.ownerMemberId, others),
        };
      },
    );
    this.publish(member.roomId, request.id, 'CANCELLED');
    const result = await this.toDto(member, request);
    if (reviewerMemberId) {
      await this.notifications.notifyMembers([reviewerMemberId], {
        roomId: member.roomId,
        type: 'leave.cancelled',
        title: 'Đã rút yêu cầu rời phòng',
        body: `${result.member.displayName} sẽ ở lại phòng`,
        data: { leaveRequestId: request.id },
        actorUserId: member.userId,
      });
    }
    return result;
  }

  async reject(
    member: RoomMembership,
    requestId: string,
    rejectReason: string,
  ): Promise<LeaveRequestDto> {
    const request = await this.db.transaction(async (tx) => {
      const { pending } = await this.lockForReview(tx, member, requestId);
      const [rejected] = await tx
        .update(leaveRequests)
        .set({
          status: 'REJECTED',
          rejectReason,
          reviewedByMemberId: member.id,
          resolvedAt: sql`clock_timestamp()`,
        })
        .where(eq(leaveRequests.id, pending.id))
        .returning();
      await this.audit(tx, member, pending.id, 'rejected');
      return rejected;
    });
    this.publish(member.roomId, request.id, 'REJECTED');
    await this.notifications.notifyMembers([request.memberId], {
      roomId: member.roomId,
      type: 'leave.rejected',
      title: 'Yêu cầu rời phòng bị từ chối',
      body: rejectReason,
      data: { leaveRequestId: request.id },
      actorUserId: member.userId,
    });
    return this.toDto(member, request);
  }

  async approve(
    member: RoomMembership,
    requestId: string,
  ): Promise<LeaveRequestDto> {
    const { roomId } = member;
    const done = await this.db.transaction(async (tx) => {
      const { room, pending, others } = await this.lockForReview(
        tx,
        member,
        requestId,
      );
      const leaverId = pending.memberId;
      const ownerLeaves = room.ownerMemberId === leaverId;
      const archives = others.length === 0;
      await requireSettled(tx, leaverId);

      const fundRefund = await this.payRefund(tx, member, pending, archives);
      const [approved] = await tx
        .update(leaveRequests)
        .set({
          status: 'APPROVED',
          // The reviewer of an owner's request is the one who takes over.
          successorMemberId: ownerLeaves && !archives ? member.id : null,
          fundRefund,
          reviewedByMemberId: member.id,
          resolvedAt: sql`clock_timestamp()`,
        })
        .where(eq(leaveRequests.id, pending.id))
        .returning();

      const balances = await this.roomNets(tx, roomId);
      await tx.insert(settlements).values({
        roomId,
        kind: 'LEAVE',
        leaveRequestId: pending.id,
        balances,
        transfers: settleUp(balances),
        createdByMemberId: member.id,
      });

      if (archives) {
        await tx
          .update(rooms)
          .set({ status: 'ARCHIVED', ownerMemberId: null })
          .where(eq(rooms.id, roomId));
        await tx
          .update(roomMembers)
          .set({ role: 'MEMBER' })
          .where(eq(roomMembers.id, leaverId));
      } else if (ownerLeaves) {
        await transferOwnership(tx, roomId, leaverId, member.id, {
          reason: 'LEAVE',
          leaveRequestId: pending.id,
        });
      }
      const departure = await departMember(tx, roomId, leaverId, 'LEFT');
      await this.audit(tx, member, pending.id, 'approved');

      const names = await this.people([leaverId, member.id], tx);
      const text = [
        `${names.get(leaverId)!.displayName} đã rời phòng.`,
        ...(ownerLeaves
          ? [`${names.get(member.id)!.displayName} là chủ phòng mới.`]
          : []),
      ].join(' ');
      return {
        request: approved,
        roomName: room.name,
        archives,
        departure,
        text,
        messageId: archives
          ? null
          : await this.chat.insertSystemMessage(tx, roomId, text),
      };
    });

    const { request, roomName, archives, departure, text, messageId } = done;
    this.publish(roomId, request.id, 'APPROVED');
    if (messageId) await this.chat.publishSystemMessage(roomId, messageId);
    await this.notifications.notifyMembers([request.memberId], {
      roomId,
      type: 'leave.approved',
      title: `Bạn đã rời phòng ${roomName}`,
      body:
        request.fundRefund > 0
          ? `Quỹ chung hoàn lại cho bạn ${formatVnd(request.fundRefund)}`
          : 'Công nợ của bạn trong phòng đã được tất toán',
      data: { leaveRequestId: request.id },
      actorUserId: member.userId,
    });
    if (!archives) {
      if (request.fundRefund > 0)
        this.events.publish('fund:changed', { roomId });
      await this.notifications.notifyRoom({
        roomId,
        type: 'member.left',
        title: 'Có người rời phòng',
        body: text,
        data: { memberId: request.memberId },
        actorUserId: member.userId,
      });
      // The reviewer is the owner now, whether or not they were before.
      await this.members.announceDeparture(roomId, member.id, departure);
    }
    return this.toDto(member, request);
  }

  /** Locks the room and rechecks that the caller is still in it. */
  private async lockRoom(tx: Transaction, member: RoomMembership) {
    const [room] = await tx
      .select()
      .from(rooms)
      .where(eq(rooms.id, member.roomId))
      .for('update');
    const [active] = await tx
      .select({ id: roomMembers.id })
      .from(roomMembers)
      .where(
        and(eq(roomMembers.id, member.id), eq(roomMembers.status, 'ACTIVE')),
      );
    if (room?.status !== 'ACTIVE' || !active) {
      throw new ForbiddenException('Active room membership is required');
    }
    return room;
  }

  private async lockPending(
    tx: Transaction,
    roomId: string,
    id: string,
  ): Promise<LeaveRequest> {
    const [request] = await tx
      .select()
      .from(leaveRequests)
      .where(and(eq(leaveRequests.roomId, roomId), eq(leaveRequests.id, id)))
      .for('update');
    if (!request) throw new NotFoundException('Leave request not found');
    if (request.status !== 'PENDING') {
      throw new ConflictException(
        `The leave request is already ${request.status.toLowerCase()}`,
      );
    }
    return request;
  }

  private async lockForReview(
    tx: Transaction,
    member: RoomMembership,
    requestId: string,
  ) {
    const room = await this.lockRoom(tx, member);
    const pending = await this.lockPending(tx, member.roomId, requestId);
    const others = await otherActiveMembers(
      tx,
      member.roomId,
      pending.memberId,
    );
    if (reviewerOf(pending, room.ownerMemberId, others) !== member.id) {
      throw new ForbiddenException('This leave request is not yours to review');
    }
    return { room, pending, others };
  }

  /** Takes the leaver's part out of the locked fund and records it. */
  private async payRefund(
    tx: Transaction,
    reviewer: RoomMembership,
    request: LeaveRequest,
    alone: boolean,
  ): Promise<number> {
    const { roomId, memberId } = request;
    const [fund] = await tx
      .select({ balance: roomFunds.balance })
      .from(roomFunds)
      .where(eq(roomFunds.roomId, roomId))
      .for('update');
    if (!fund) return 0;
    const amount = await this.refundFor(tx, roomId, memberId, alone);
    if (amount === 0) return 0;
    await tx
      .update(roomFunds)
      .set({ balance: fund.balance - amount, updatedAt: new Date() })
      .where(eq(roomFunds.roomId, roomId));
    await tx.insert(fundTxns).values({
      roomId,
      memberId,
      recordedByMemberId: reviewer.id,
      kind: 'REFUND',
      amount,
      leaveRequestId: request.id,
      status: 'CONFIRMED',
      reviewedByMemberId: reviewer.id,
      createdAt: sql`clock_timestamp()`,
      resolvedAt: sql`clock_timestamp()`,
    });
    return amount;
  }

  private async refundFor(
    db: Reader,
    roomId: string,
    memberId: string,
    alone: boolean,
  ): Promise<number> {
    const [fund] = await db
      .select({ balance: roomFunds.balance })
      .from(roomFunds)
      .where(eq(roomFunds.roomId, roomId));
    if (!fund) return 0;
    const [sums] = await db
      .select({
        mine: sql`coalesce(sum(${fundTxns.amount}) filter (where ${fundTxns.memberId} = ${memberId}), 0)`.mapWith(
          Number,
        ),
        all: sql`coalesce(sum(${fundTxns.amount}), 0)`.mapWith(Number),
      })
      .from(fundTxns)
      .innerJoin(roomMembers, eq(roomMembers.id, fundTxns.memberId))
      .where(
        and(
          eq(fundTxns.roomId, roomId),
          eq(fundTxns.kind, 'CONTRIBUTE'),
          eq(fundTxns.status, 'CONFIRMED'),
          eq(roomMembers.status, 'ACTIVE'),
        ),
      );
    return fundShare({
      balance: fund.balance,
      contributed: sums.mine,
      contributedByAll: sums.all,
      alone,
    });
  }

  private async dues(db: Reader, memberId: string): Promise<Dues> {
    const sent = eq(payments.fromMemberId, memberId);
    const received = eq(payments.toMemberId, memberId);
    const [balance] = await db
      .select({ net: memberBalances.net })
      .from(memberBalances)
      .where(eq(memberBalances.memberId, memberId));
    const [pending] = await db
      .select({
        sent: sql`coalesce(sum(${payments.amount}) filter (where ${sent}), 0)`.mapWith(
          Number,
        ),
        received:
          sql`coalesce(sum(${payments.amount}) filter (where ${received}), 0)`.mapWith(
            Number,
          ),
        count: sql<number>`count(*)::int`,
      })
      .from(payments)
      .where(and(eq(payments.status, 'PENDING'), or(sent, received)));
    return {
      net: balance?.net ?? 0,
      pendingSent: pending.sent,
      pendingReceived: pending.received,
      pendingPayments: pending.count,
      pendingContributions: await db.$count(
        fundTxns,
        and(eq(fundTxns.memberId, memberId), eq(fundTxns.status, 'PENDING')),
      ),
      openLoans: await countOpenLoans(db, memberId),
    };
  }

  /** Balances of the active members and of former ones who still have one. */
  private roomNets(db: Reader, roomId: string): Promise<MemberNet[]> {
    return db
      .select({ memberId: memberBalances.memberId, net: memberBalances.net })
      .from(memberBalances)
      .innerJoin(roomMembers, eq(roomMembers.id, memberBalances.memberId))
      .where(
        and(
          eq(memberBalances.roomId, roomId),
          or(eq(roomMembers.status, 'ACTIVE'), ne(memberBalances.net, 0)),
        ),
      )
      .orderBy(asc(roomMembers.joinedAt), asc(roomMembers.id));
  }

  private async people(
    memberIds: string[],
    db: Reader = this.db,
  ): Promise<Map<string, Person>> {
    if (memberIds.length === 0) return new Map();
    const rows = await db
      .select({
        memberId: roomMembers.id,
        displayName: users.displayName,
        avatarUrl: users.avatarUrl,
        avatarFileId: users.avatarFileId,
      })
      .from(roomMembers)
      .innerJoin(users, eq(users.id, roomMembers.userId))
      .where(inArray(roomMembers.id, memberIds));
    return new Map(
      rows.map(({ avatarFileId, avatarUrl, ...person }) => [
        person.memberId,
        {
          ...person,
          avatarUrl: this.fileUrls.resolveAvatarUrl(avatarFileId, avatarUrl),
        },
      ]),
    );
  }

  private async toDto(
    viewer: RoomMembership,
    request: LeaveRequest,
  ): Promise<LeaveRequestDto> {
    const pending = request.status === 'PENDING';
    let reviewerId = request.reviewedByMemberId;
    let successorId = request.successorMemberId;
    let willArchive = false;
    let { fundRefund } = request;
    let blockers: LeaveRequestDto['blockers'] = [];
    if (pending) {
      const { roomId, memberId } = request;
      const [room] = await this.db
        .select({ ownerMemberId: rooms.ownerMemberId })
        .from(rooms)
        .where(eq(rooms.id, roomId));
      const others = await otherActiveMembers(this.db, roomId, memberId);
      reviewerId = reviewerOf(request, room.ownerMemberId, others);
      willArchive = others.length === 0;
      successorId =
        room.ownerMemberId === memberId && !willArchive ? reviewerId : null;
      fundRefund = await this.refundFor(this.db, roomId, memberId, willArchive);
      blockers = approvalBlockers(await this.dues(this.db, memberId));
      if (!reviewerId) blockers.push('NO_SUCCESSOR');
    }
    const people = await this.people(
      [request.memberId, successorId, reviewerId].filter((id) => id !== null),
    );
    return {
      id: request.id,
      status: request.status,
      member: people.get(request.memberId)!,
      successor: successorId ? people.get(successorId)! : null,
      reviewer: reviewerId ? people.get(reviewerId)! : null,
      note: request.note,
      fundRefund,
      paidDeposit: await paidDepositOf(this.db, request.memberId),
      depositReturned: request.depositReturned,
      willArchive,
      blockers,
      requestedAt: request.requestedAt,
      resolvedAt: request.resolvedAt,
      rejectReason: request.rejectReason,
      canReview: pending && reviewerId === viewer.id,
    };
  }

  private publish(roomId: string, requestId: string, status: LeaveStatus) {
    this.events.publish('request:status', {
      roomId,
      kind: 'LEAVE',
      requestId,
      status,
    });
  }

  private async audit(
    tx: Transaction,
    actor: RoomMembership,
    requestId: string,
    action: 'submitted' | 'cancelled' | 'approved' | 'rejected',
  ) {
    await tx.insert(auditLogs).values({
      roomId: actor.roomId,
      actorUserId: actor.userId,
      entityType: 'leave_request',
      entityId: requestId,
      action: `leave_request.${action}`,
    });
  }
}

/** Checks the chosen successor; null when nobody has to take over. */
function requireSuccessor(
  isOwner: boolean,
  others: readonly Candidate[],
  chosenMemberId: string | undefined,
): string | null {
  const invalid = (message: string) =>
    new UnprocessableEntityException({
      message,
      details: [{ field: 'successorMemberId', message }],
    });
  if (!isOwner || others.length === 0) {
    if (chosenMemberId) throw invalid('Only a room owner picks a successor');
    return null;
  }
  const eligible = others.filter((member) => member.canSignIn);
  if (eligible.length === 0) {
    throw new ConflictException(
      'The other members have locked accounts. Remove them first',
    );
  }
  if (!chosenMemberId) throw invalid('Owner must choose a successor');
  if (!eligible.some((member) => member.memberId === chosenMemberId)) {
    throw invalid('The successor must be another active member of this room');
  }
  return chosenMemberId;
}
