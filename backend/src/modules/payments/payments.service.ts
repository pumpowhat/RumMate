import {
  BadRequestException,
  ConflictException,
  ForbiddenException,
  Inject,
  Injectable,
  NotFoundException,
  UnprocessableEntityException,
} from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { and, asc, count, desc, eq, inArray, sql } from 'drizzle-orm';
import { alias } from 'drizzle-orm/pg-core';
import { toBuffer } from 'qrcode';
import type { RoomMembership } from '../../common/guards/access.types.js';
import {
  ROOM_MEMBERSHIP_READER,
  type RoomMembershipReader,
} from '../../common/guards/room-membership-reader.js';
import { decodeCursor, encodeCursor } from '../../common/utils/cursor.js';
import type { Database, Transaction } from '../../database/database.types.js';
import {
  expenseSplits,
  expenses,
  files,
  memberBalances,
  payments,
  roomMembers,
  users,
} from '../../database/schema/index.js';
import { ChatGateway } from '../chat/chat.gateway.js';
import { FileUrlSigner } from '../files/file-url-signer.js';
import { formatVnd } from '../notifications/format.js';
import { NotificationsService } from '../notifications/notifications.service.js';
import type {
  BankAccountDto,
  BankAccountInputDto,
  CreatePaymentDto,
  ListPaymentsDto,
  MyBankAccountDto,
  PaymentDto,
  PaymentPageDto,
  RejectPaymentDto,
} from './payments.dto.js';
import { findBank, vietQrMessage, vietQrPayload } from './vietqr.js';

function unprocessable(field: string, message: string) {
  return new UnprocessableEntityException({
    message,
    details: [{ field, message }],
  });
}

const alreadyResolved = () => new ConflictException('Payment already resolved');

const fromMember = alias(roomMembers, 'from_member');
const toMember = alias(roomMembers, 'to_member');
const fromUser = alias(users, 'from_user');
const toUser = alias(users, 'to_user');
const resent = alias(payments, 'resent_payment');

const paymentFields = {
  id: payments.id,
  roomId: payments.roomId,
  amount: payments.amount,
  status: payments.status,
  proofFileId: payments.proofFileId,
  expenseId: payments.expenseId,
  note: payments.note,
  rejectReason: payments.rejectReason,
  rejectNote: payments.rejectNote,
  resendOfPaymentId: payments.resendOfPaymentId,
  createdAt: payments.createdAt,
  resolvedAt: payments.resolvedAt,
  fromId: payments.fromMemberId,
  fromName: fromUser.displayName,
  fromAvatar: fromUser.avatarUrl,
  fromAvatarFileId: fromUser.avatarFileId,
  toId: payments.toMemberId,
  toName: toUser.displayName,
  toAvatar: toUser.avatarUrl,
  toAvatarFileId: toUser.avatarFileId,
  resentId: resent.id,
};

function selectPayments(db: Database | Transaction) {
  return db
    .select(paymentFields)
    .from(payments)
    .innerJoin(fromMember, eq(fromMember.id, payments.fromMemberId))
    .innerJoin(fromUser, eq(fromUser.id, fromMember.userId))
    .innerJoin(toMember, eq(toMember.id, payments.toMemberId))
    .innerJoin(toUser, eq(toUser.id, toMember.userId))
    .leftJoin(resent, eq(resent.resendOfPaymentId, payments.id));
}

type PaymentRow = Awaited<ReturnType<typeof selectPayments>>[number];

/**
 * F17 payments (README §6.2 `PAYMENT`, §8.3): the payer sends a transfer
 * screenshot, the receiver confirms or rejects it. Balances move only when the
 * receiver confirms, in the same transaction.
 */
@Injectable()
export class PaymentsService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(ChatGateway) private readonly events: ChatGateway,
    @Inject(ROOM_MEMBERSHIP_READER)
    private readonly memberships: RoomMembershipReader,
    @Inject(NotificationsService)
    private readonly notifications: NotificationsService,
    @Inject(FileUrlSigner) private readonly fileUrls: FileUrlSigner,
  ) {}

  async create(
    member: RoomMembership,
    dto: CreatePaymentDto,
  ): Promise<PaymentDto> {
    const toMemberId = dto.toMemberId.toLowerCase();
    if (toMemberId === member.id) {
      throw new BadRequestException({
        message: 'You cannot pay yourself',
        details: [{ field: 'toMemberId', message: 'You cannot pay yourself' }],
      });
    }
    const id = await this.db.transaction(async (tx) => {
      // A leave approval holds the leaving member's balance lock while it
      // checks for pending payments, so the two cannot interleave (§6.2).
      await lockBalances(tx, member.roomId, [member.id, toMemberId]);
      const active = await activeMembers(tx, member.roomId, [
        member.id,
        toMemberId,
      ]);
      if (!active.has(member.id)) {
        throw new ForbiddenException('Active room membership is required');
      }
      if (!active.has(toMemberId)) {
        throw unprocessable(
          'toMemberId',
          'toMemberId must be an active member of this room',
        );
      }
      await requireRoomFile(tx, member.roomId, dto.proofFileId);
      if (dto.expenseId) {
        await requirePayableExpense(
          tx,
          member.roomId,
          dto.expenseId,
          member.id,
          toMemberId,
        );
      }
      if (dto.resendOfPaymentId) {
        await requireResendable(
          tx,
          member.roomId,
          dto.resendOfPaymentId,
          member.id,
          toMemberId,
        );
      }
      const [row] = await tx
        .insert(payments)
        .values({
          roomId: member.roomId,
          fromMemberId: member.id,
          toMemberId,
          amount: dto.amount,
          proofFileId: dto.proofFileId.toLowerCase(),
          expenseId: dto.expenseId?.toLowerCase() ?? null,
          resendOfPaymentId: dto.resendOfPaymentId?.toLowerCase() ?? null,
          note: dto.note ?? null,
        })
        .returning({ id: payments.id });
      return row.id;
    });
    return this.resolved(id, member.id);
  }

  async list(
    member: RoomMembership,
    query: ListPaymentsDto,
  ): Promise<PaymentPageDto> {
    const position = query.cursor ? decodeCursor(query.cursor) : null;
    const rows = await selectPayments(this.db)
      .where(
        and(
          eq(payments.roomId, member.roomId),
          query.box === 'inbox'
            ? eq(payments.toMemberId, member.id)
            : query.box === 'sent'
              ? eq(payments.fromMemberId, member.id)
              : undefined,
          query.status ? eq(payments.status, query.status) : undefined,
          position
            ? sql`(${payments.createdAt}, ${payments.id}) < (${position.createdAt}::timestamptz, ${position.id}::uuid)`
            : undefined,
        ),
      )
      .orderBy(desc(payments.createdAt), desc(payments.id))
      .limit(query.limit + 1);
    const items = rows
      .slice(0, query.limit)
      .map((row) => toPayment(row, member.id, this.fileUrls));
    const last = items.at(-1);
    const [{ pending }] = await this.db
      .select({ pending: count() })
      .from(payments)
      .where(
        and(
          eq(payments.roomId, member.roomId),
          eq(payments.toMemberId, member.id),
          eq(payments.status, 'PENDING'),
        ),
      );
    return {
      items,
      nextCursor:
        rows.length > query.limit && last
          ? encodeCursor({
              createdAt: last.createdAt.toISOString(),
              id: last.id,
            })
          : null,
      myMemberId: member.id,
      pendingForMe: pending,
    };
  }

  async get(userId: string, id: string): Promise<PaymentDto> {
    const row = await this.readRow(id.toLowerCase());
    const member = await this.requireMember(row.roomId, userId);
    return toPayment(row, member.id, this.fileUrls);
  }

  /** Only the receiver confirms; both balances move in this transaction. */
  async confirm(userId: string, id: string): Promise<PaymentDto> {
    const paymentId = id.toLowerCase();
    const member = await this.memberOf(userId, paymentId);
    await this.db.transaction(async (tx) => {
      const locked = await lockPayment(tx, paymentId);
      if (locked.toMemberId !== member.id) {
        throw new ForbiddenException('Only the receiver can confirm a payment');
      }
      if (locked.status !== 'PENDING') throw alreadyResolved();
      await lockBalances(tx, locked.roomId, [
        locked.fromMemberId,
        locked.toMemberId,
      ]);
      const active = await activeMembers(tx, locked.roomId, [
        locked.fromMemberId,
        locked.toMemberId,
      ]);
      if (active.size < 2) {
        throw new ConflictException(
          'This payment involves a member who is no longer in the room',
        );
      }
      await tx
        .update(payments)
        .set({ status: 'CONFIRMED', resolvedAt: sql`clock_timestamp()` })
        .where(eq(payments.id, paymentId));
      // The payer paid off debt (their net rises); the receiver was repaid.
      await moveBalance(tx, locked.fromMemberId, locked.amount);
      await moveBalance(tx, locked.toMemberId, -locked.amount);
    });
    return this.resolved(paymentId, member.id);
  }

  async reject(
    userId: string,
    id: string,
    dto: RejectPaymentDto,
  ): Promise<PaymentDto> {
    const paymentId = id.toLowerCase();
    const member = await this.memberOf(userId, paymentId);
    await this.db.transaction(async (tx) => {
      const locked = await lockPayment(tx, paymentId);
      if (locked.toMemberId !== member.id) {
        throw new ForbiddenException('Only the receiver can reject a payment');
      }
      if (locked.status !== 'PENDING') throw alreadyResolved();
      await tx
        .update(payments)
        .set({
          status: 'REJECTED',
          rejectReason: dto.reason,
          rejectNote: dto.note ?? null,
          resolvedAt: sql`clock_timestamp()`,
        })
        .where(eq(payments.id, paymentId));
    });
    return this.resolved(paymentId, member.id);
  }

  async cancel(userId: string, id: string): Promise<PaymentDto> {
    const paymentId = id.toLowerCase();
    const member = await this.memberOf(userId, paymentId);
    await this.db.transaction(async (tx) => {
      const locked = await lockPayment(tx, paymentId);
      if (locked.fromMemberId !== member.id) {
        throw new ForbiddenException('Only the sender can cancel a payment');
      }
      if (locked.status !== 'PENDING') throw alreadyResolved();
      await tx
        .update(payments)
        .set({ status: 'CANCELLED', resolvedAt: sql`clock_timestamp()` })
        .where(eq(payments.id, paymentId));
    });
    return this.resolved(paymentId, member.id);
  }

  /**
   * A PNG VietQR for paying `memberId`: their bank, account, the amount and a
   * message naming the payer. 404 when they have not added a bank account.
   */
  async vietQr(
    member: RoomMembership,
    memberId: string,
    amount: number | undefined,
  ): Promise<Buffer> {
    const { account, message } = await this.payee(member, memberId);
    const payload = vietQrPayload({
      bankBin: account.bankBin,
      accountNumber: account.accountNumber,
      amount,
      message,
    });
    return toBuffer(payload, { type: 'png', width: 512, margin: 2 });
  }

  /**
   * The bank account to pay `memberId` at, for the payer to read or copy, and
   * the transfer message the QR carries. 404 when they have none.
   */
  async memberBankAccount(
    member: RoomMembership,
    memberId: string,
  ): Promise<BankAccountDto & { transferMessage: string }> {
    const { account, message } = await this.payee(member, memberId);
    const { bankBin, bankName, accountNumber, accountName } = account;
    return {
      bankBin,
      bankName,
      accountNumber,
      accountName,
      transferMessage: message,
    };
  }

  private async payee(member: RoomMembership, memberId: string) {
    const ids = [member.id, memberId.toLowerCase()];
    const rows = await this.db
      .select({
        id: roomMembers.id,
        displayName: users.displayName,
        bankBin: users.bankBin,
        accountNumber: users.bankAccountNumber,
        accountName: users.bankAccountName,
      })
      .from(roomMembers)
      .innerJoin(users, eq(users.id, roomMembers.userId))
      .where(
        and(
          eq(roomMembers.roomId, member.roomId),
          eq(roomMembers.status, 'ACTIVE'),
          inArray(roomMembers.id, ids),
        ),
      );
    const receiver = rows.find((row) => row.id === ids[1]);
    const payer = rows.find((row) => row.id === member.id);
    if (!receiver || receiver.id === member.id) {
      throw new NotFoundException('Member not found');
    }
    const account = toBankAccount(receiver);
    if (!account) {
      throw new NotFoundException('This member has not added a bank account');
    }
    return {
      account,
      message: vietQrMessage(`RM ${payer?.displayName ?? ''}`),
    };
  }

  async bankAccount(userId: string): Promise<MyBankAccountDto> {
    const [row] = await this.db
      .select({
        bankBin: users.bankBin,
        accountNumber: users.bankAccountNumber,
        accountName: users.bankAccountName,
      })
      .from(users)
      .where(eq(users.id, userId));
    return { account: toBankAccount(row) };
  }

  async saveBankAccount(
    userId: string,
    dto: BankAccountInputDto,
  ): Promise<BankAccountDto> {
    const [row] = await this.db
      .update(users)
      .set({
        bankBin: dto.bankBin,
        bankAccountNumber: dto.accountNumber,
        // Banks print holder names in capitals without marks; keep what the
        // user typed, the QR only carries the BIN and the account number.
        bankAccountName: dto.accountName,
      })
      .where(eq(users.id, userId))
      .returning({
        bankBin: users.bankBin,
        accountNumber: users.bankAccountNumber,
        accountName: users.bankAccountName,
      });
    return toBankAccount(row)!;
  }

  async removeBankAccount(userId: string): Promise<void> {
    await this.db
      .update(users)
      .set({ bankBin: null, bankAccountNumber: null, bankAccountName: null })
      .where(eq(users.id, userId));
  }

  /** Reads a payment after its transaction and tells the room. */
  private async resolved(
    paymentId: string,
    viewerMemberId: string,
  ): Promise<PaymentDto> {
    const payment = toPayment(
      await this.readRow(paymentId),
      viewerMemberId,
      this.fileUrls,
    );
    this.publish(payment);
    await this.notify(payment);
    return payment;
  }

  /** The other side of each transition hears about it (README §7.5). */
  private notify(payment: PaymentDto) {
    const amount = formatVnd(payment.amount);
    const { from, to } = payment;
    const message = {
      PENDING: {
        to: to.memberId,
        title: 'Xác nhận thanh toán',
        body: `${from.displayName} báo đã chuyển cho bạn ${amount}`,
      },
      CONFIRMED: {
        to: from.memberId,
        title: 'Thanh toán đã được xác nhận',
        body: `${to.displayName} đã xác nhận nhận ${amount}`,
      },
      REJECTED: {
        to: from.memberId,
        title: 'Thanh toán bị từ chối',
        body: `${to.displayName} đã từ chối khoản ${amount}`,
      },
      CANCELLED: {
        to: to.memberId,
        title: 'Thanh toán đã bị huỷ',
        body: `${from.displayName} đã huỷ khoản ${amount}`,
      },
    }[payment.status];
    return this.notifications.notifyMembers([message.to], {
      roomId: payment.roomId,
      type: `payment.${payment.status.toLowerCase()}`,
      title: message.title,
      body: message.body,
      data: { paymentId: payment.id },
    });
  }

  private publish(payment: PaymentDto) {
    this.events.publish('payment:status', {
      roomId: payment.roomId,
      paymentId: payment.id,
      status: payment.status,
      fromMemberId: payment.from.memberId,
      toMemberId: payment.to.memberId,
      amount: payment.amount,
    });
  }

  private async readRow(id: string): Promise<PaymentRow> {
    const [row] = await selectPayments(this.db).where(eq(payments.id, id));
    if (!row) throw new NotFoundException('Payment not found');
    return row;
  }

  /** The caller's active membership in the payment's room. */
  private async memberOf(
    userId: string,
    paymentId: string,
  ): Promise<RoomMembership> {
    const [found] = await this.db
      .select({ roomId: payments.roomId })
      .from(payments)
      .where(eq(payments.id, paymentId));
    if (!found) throw new NotFoundException('Payment not found');
    return this.requireMember(found.roomId, userId);
  }

  private async requireMember(
    roomId: string,
    userId: string,
  ): Promise<RoomMembership> {
    const member = await this.memberships.findActiveMember(roomId, userId);
    if (!member) {
      throw new ForbiddenException('Active room membership is required');
    }
    return member;
  }
}

/** `viewerMemberId` decides which actions the caller sees. */
function toPayment(
  row: PaymentRow,
  viewerMemberId: string,
  fileUrls: FileUrlSigner,
): PaymentDto {
  const pending = row.status === 'PENDING';
  return {
    id: row.id,
    roomId: row.roomId,
    from: {
      memberId: row.fromId,
      displayName: row.fromName,
      avatarUrl: fileUrls.resolveAvatarUrl(
        row.fromAvatarFileId,
        row.fromAvatar,
      ),
    },
    to: {
      memberId: row.toId,
      displayName: row.toName,
      avatarUrl: fileUrls.resolveAvatarUrl(row.toAvatarFileId, row.toAvatar),
    },
    amount: row.amount,
    status: row.status,
    proofFileId: row.proofFileId,
    expenseId: row.expenseId,
    note: row.note,
    rejectReason: row.rejectReason,
    rejectNote: row.rejectNote,
    resendOfPaymentId: row.resendOfPaymentId,
    direction:
      row.fromId === viewerMemberId
        ? 'SENT'
        : row.toId === viewerMemberId
          ? 'RECEIVED'
          : 'OTHER',
    canRespond: pending && row.toId === viewerMemberId,
    canCancel: pending && row.fromId === viewerMemberId,
    canResend:
      row.status === 'REJECTED' &&
      row.resentId === null &&
      row.fromId === viewerMemberId,
    createdAt: row.createdAt,
    resolvedAt: row.resolvedAt,
  };
}

function toBankAccount(
  row:
    | {
        bankBin: string | null;
        accountNumber: string | null;
        accountName: string | null;
      }
    | undefined,
): BankAccountDto | null {
  if (!row?.bankBin || !row.accountNumber || !row.accountName) return null;
  return {
    bankBin: row.bankBin,
    bankName: findBank(row.bankBin)?.name ?? row.bankBin,
    accountNumber: row.accountNumber,
    accountName: row.accountName,
  };
}

async function lockPayment(tx: Transaction, id: string) {
  const [row] = await tx
    .select({
      roomId: payments.roomId,
      fromMemberId: payments.fromMemberId,
      toMemberId: payments.toMemberId,
      amount: payments.amount,
      status: payments.status,
    })
    .from(payments)
    .where(eq(payments.id, id))
    .for('update');
  if (!row) throw new NotFoundException('Payment not found');
  return row;
}

/** Locks balance rows in `member_id` order so concurrent writers cannot deadlock. */
async function lockBalances(
  tx: Transaction,
  roomId: string,
  memberIds: string[],
): Promise<void> {
  await tx
    .select({ memberId: memberBalances.memberId })
    .from(memberBalances)
    .where(
      and(
        eq(memberBalances.roomId, roomId),
        inArray(memberBalances.memberId, memberIds),
      ),
    )
    .orderBy(asc(memberBalances.memberId))
    .for('update');
}

async function activeMembers(
  tx: Transaction,
  roomId: string,
  memberIds: string[],
): Promise<Set<string>> {
  const rows = await tx
    .select({ id: roomMembers.id })
    .from(roomMembers)
    .where(
      and(
        eq(roomMembers.roomId, roomId),
        eq(roomMembers.status, 'ACTIVE'),
        inArray(roomMembers.id, memberIds),
      ),
    );
  return new Set(rows.map((row) => row.id));
}

async function moveBalance(tx: Transaction, memberId: string, delta: number) {
  await tx
    .update(memberBalances)
    .set({ net: sql`${memberBalances.net} + ${delta}`, updatedAt: new Date() })
    .where(eq(memberBalances.memberId, memberId));
}

async function requireRoomFile(tx: Transaction, roomId: string, id: string) {
  const [file] = await tx
    .select({ id: files.id })
    .from(files)
    .where(and(eq(files.id, id.toLowerCase()), eq(files.roomId, roomId)));
  if (!file) {
    throw unprocessable(
      'proofFileId',
      'proofFileId must be a file uploaded to this room',
    );
  }
}

/** The receiver paid the expense and the sender owes a share of it (§6.2). */
async function requirePayableExpense(
  tx: Transaction,
  roomId: string,
  expenseId: string,
  fromMemberId: string,
  toMemberId: string,
) {
  const [row] = await tx
    .select({ id: expenses.id })
    .from(expenses)
    .innerJoin(
      expenseSplits,
      and(
        eq(expenseSplits.expenseId, expenses.id),
        eq(expenseSplits.memberId, fromMemberId),
      ),
    )
    .where(
      and(
        eq(expenses.roomId, roomId),
        eq(expenses.id, expenseId.toLowerCase()),
        eq(expenses.payerMemberId, toMemberId),
        sql`${expenses.deletedAt} is null`,
        sql`${expenseSplits.share} > 0`,
      ),
    );
  if (!row) {
    throw unprocessable(
      'expenseId',
      'expenseId must be a live expense paid by the receiver that you share in',
    );
  }
}

/** A rejected payment of the caller to the same receiver, not resent yet. */
async function requireResendable(
  tx: Transaction,
  roomId: string,
  paymentId: string,
  fromMemberId: string,
  toMemberId: string,
) {
  const id = paymentId.toLowerCase();
  const [original] = await tx
    .select({
      fromMemberId: payments.fromMemberId,
      toMemberId: payments.toMemberId,
      status: payments.status,
    })
    .from(payments)
    .where(and(eq(payments.roomId, roomId), eq(payments.id, id)))
    .for('update');
  if (
    !original ||
    original.fromMemberId !== fromMemberId ||
    original.toMemberId !== toMemberId ||
    original.status !== 'REJECTED'
  ) {
    throw unprocessable(
      'resendOfPaymentId',
      'resendOfPaymentId must be your rejected payment to the same member',
    );
  }
  const [already] = await tx
    .select({ id: payments.id })
    .from(payments)
    .where(eq(payments.resendOfPaymentId, id));
  if (already) throw new ConflictException('This payment was already resent');
}
