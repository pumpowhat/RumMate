import {
  ConflictException,
  ForbiddenException,
  Inject,
  Injectable,
  NotFoundException,
} from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { and, asc, desc, eq, isNull, or, sql } from 'drizzle-orm';
import { alias } from 'drizzle-orm/pg-core';
import {
  Permission,
  type RoomMembership,
} from '../../common/guards/access.types.js';
import {
  ROOM_MEMBERSHIP_READER,
  type RoomMembershipReader,
} from '../../common/guards/room-membership-reader.js';
import type { Database, Transaction } from '../../database/database.types.js';
import {
  expenses,
  files,
  messages,
  receiptScans,
  roomMembers,
  rooms,
} from '../../database/schema/index.js';
import { ChatGateway } from '../chat/chat.gateway.js';
import { ChatService } from '../chat/chat.service.js';
import { type ExpenseCategory } from '../expenses/dto/expense.dto.js';
import { ExpensesService } from '../expenses/expenses.service.js';
import { StorageService } from '../files/storage.service.js';
import { parseReceiptJson, type ReceiptConfidence } from './receipt-parser.js';
import { RECEIPT_READER, type ReceiptReader } from './receipt-reader.js';
import type {
  CancelReceiptResponseDto,
  ConfirmReceiptDto,
  ConfirmReceiptResponseDto,
  ReceiptDraftDto,
  ReceiptDuplicateDto,
  ScanReceiptDto,
} from './receipts.dto.js';

@Injectable()
export class ReceiptsService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(StorageService) private readonly storage: StorageService,
    @Inject(RECEIPT_READER) private readonly reader: ReceiptReader,
    @Inject(ExpensesService) private readonly expenses: ExpensesService,
    @Inject(ChatService) private readonly chat: ChatService,
    @Inject(ChatGateway) private readonly chatEvents: ChatGateway,
    @Inject(ROOM_MEMBERSHIP_READER)
    private readonly memberships: RoomMembershipReader,
  ) {}

  async scan(
    member: RoomMembership,
    dto: ScanReceiptDto,
  ): Promise<ReceiptDraftDto> {
    const fileId = dto.fileId.toLowerCase();
    const [file] = await this.db
      .select({
        id: files.id,
        storageKey: files.storageKey,
        mimeType: files.mimeType,
        sha256: files.sha256,
      })
      .from(files)
      .where(and(eq(files.id, fileId), eq(files.roomId, member.roomId)));
    if (!file) {
      throw new NotFoundException('File not found');
    }

    const bytes = await this.storage.readBytes(file.storageKey);
    const rawText = await this.reader.read({ bytes, mimeType: file.mimeType });
    const parsed = parseReceiptJson(rawText);

    const { draft, message } = await this.db.transaction(async (tx) => {
      const [room] = await tx
        .select({ defaultSplitMode: rooms.defaultSplitMode })
        .from(rooms)
        .where(eq(rooms.id, member.roomId));
      if (!room) throw new NotFoundException('Room not found');

      const duplicateOf = await this.findDuplicate(tx, member.roomId, file.sha256, {
        total: parsed.total,
        date: parsed.date,
        store: parsed.store,
      });

      const messageId = await this.chat.insertReceiptMessage(
        tx,
        member,
        file.id,
      );
      const [inserted] = await tx
        .insert(receiptScans)
        .values({
          roomId: member.roomId,
          messageId,
          fileId: file.id,
          rawText,
          total: parsed.total,
          receiptDate: parsed.date,
          receiptTime: parsed.time,
          store: parsed.store,
          categoryGuess: parsed.category,
          fieldConfidence: parsed.confidence,
          duplicateExpenseId: duplicateOf?.expenseId ?? null,
          status: 'DRAFT',
        })
        .returning({ id: receiptScans.id });

      const message = await this.chat.readMessageById(tx, member, messageId);
      const draft: ReceiptDraftDto = {
        id: inserted.id,
        roomId: member.roomId,
        messageId,
        fileId: file.id,
        status: 'DRAFT',
        total: parsed.total,
        date: parsed.date,
        time: parsed.time,
        store: parsed.store,
        category: parsed.category,
        confidence: parsed.confidence,
        defaultSplitMode: room.defaultSplitMode,
        senderMemberId: member.id,
        canEdit: true,
        ...(duplicateOf ? { duplicateOf } : {}),
        expenseId: null,
        resolvedAt: null,
      };
      return { draft, message };
    });

    this.chat.publishNewMessage(message);
    return draft;
  }

  async get(userId: string, id: string): Promise<ReceiptDraftDto> {
    const receiptId = id.toLowerCase();
    const duplicateExpense = alias(expenses, 'duplicate_expense');
    const [row] = await this.db
      .select({
        id: receiptScans.id,
        roomId: receiptScans.roomId,
        messageId: receiptScans.messageId,
        fileId: receiptScans.fileId,
        status: receiptScans.status,
        total: receiptScans.total,
        date: receiptScans.receiptDate,
        time: receiptScans.receiptTime,
        store: receiptScans.store,
        category: receiptScans.categoryGuess,
        confidence: receiptScans.fieldConfidence,
        expenseId: receiptScans.expenseId,
        resolvedAt: receiptScans.resolvedAt,
        senderMemberId: messages.senderMemberId,
        defaultSplitMode: rooms.defaultSplitMode,
        dupId: duplicateExpense.id,
        dupAmount: duplicateExpense.amount,
        dupDate: duplicateExpense.spentOn,
      })
      .from(receiptScans)
      .innerJoin(messages, eq(messages.id, receiptScans.messageId))
      .innerJoin(rooms, eq(rooms.id, receiptScans.roomId))
      .leftJoin(
        duplicateExpense,
        and(
          eq(duplicateExpense.id, receiptScans.duplicateExpenseId),
          isNull(duplicateExpense.deletedAt),
        ),
      )
      .where(eq(receiptScans.id, receiptId));
    if (!row || !row.senderMemberId) {
      throw new NotFoundException('Receipt not found');
    }

    const member = await this.memberships.findActiveMember(row.roomId, userId);
    if (!member) {
      throw new ForbiddenException('Active room membership is required');
    }

    const duplicateOf: ReceiptDuplicateDto | undefined =
      row.dupId && row.dupAmount != null && row.dupDate != null
        ? { expenseId: row.dupId, amount: row.dupAmount, date: row.dupDate }
        : undefined;

    return {
      id: row.id,
      roomId: row.roomId,
      messageId: row.messageId,
      fileId: row.fileId,
      status: row.status,
      total: row.total,
      date: row.date,
      time: row.time,
      store: row.store,
      category: (row.category as ExpenseCategory | null) ?? 'OTHER',
      confidence: normalizeConfidence(row.confidence),
      defaultSplitMode: row.defaultSplitMode,
      senderMemberId: row.senderMemberId,
      canEdit: row.status === 'DRAFT' && row.senderMemberId === member.id,
      ...(duplicateOf ? { duplicateOf } : {}),
      expenseId: row.expenseId,
      resolvedAt: row.resolvedAt,
    };
  }

  async confirm(
    userId: string,
    id: string,
    dto: ConfirmReceiptDto,
  ): Promise<ConfirmReceiptResponseDto> {
    const receiptId = id.toLowerCase();
    const [found] = await this.db
      .select({ roomId: receiptScans.roomId })
      .from(receiptScans)
      .where(eq(receiptScans.id, receiptId));
    if (!found) {
      throw new NotFoundException('Receipt not found');
    }

    const member = await this.memberships.findActiveMember(found.roomId, userId);
    if (!member) {
      throw new ForbiddenException('Active room membership is required');
    }
    if (
      member.role !== 'OWNER' &&
      !member.permissions.includes(Permission.ExpenseCreate)
    ) {
      throw new ForbiddenException('Missing expense.create permission');
    }

    const { expenseId, messageId } = await this.db.transaction(async (tx) => {
      const [locked] = await tx
        .select({
          id: receiptScans.id,
          roomId: receiptScans.roomId,
          messageId: receiptScans.messageId,
          fileId: receiptScans.fileId,
          store: receiptScans.store,
          status: receiptScans.status,
          senderMemberId: messages.senderMemberId,
        })
        .from(receiptScans)
        .innerJoin(messages, eq(messages.id, receiptScans.messageId))
        .where(eq(receiptScans.id, receiptId))
        .for('update', { of: receiptScans });
      if (!locked) {
        throw new NotFoundException('Receipt not found');
      }
      if (locked.senderMemberId !== member.id) {
        throw new ForbiddenException('Only the sender can confirm this receipt');
      }
      if (locked.status !== 'DRAFT') {
        throw new ConflictException('Receipt already resolved');
      }

      let members = dto.splits;
      if (members === undefined) {
        if (dto.splitMode === 'EQUAL' || dto.splitMode === 'DAYS') {
          const activeMembers = await tx
            .select({ memberId: roomMembers.id })
            .from(roomMembers)
            .where(
              and(
                eq(roomMembers.roomId, locked.roomId),
                eq(roomMembers.status, 'ACTIVE'),
              ),
            )
            .orderBy(asc(roomMembers.id));
          members = activeMembers.map(({ memberId }) => ({ memberId }));
        } else {
          members = [];
        }
      }

      const title = dto.title || dto.store || locked.store || 'Hóa đơn';
      const expenseId = await this.expenses.createInTransaction(
        tx,
        member,
        {
          title,
          amount: dto.amount,
          category: dto.category,
          spentOn: dto.date,
          payerMemberId: member.id,
          splitMode: dto.splitMode,
          members,
          stayFrom: dto.stayFrom,
          stayTo: dto.stayTo,
          receiptFileId: locked.fileId,
          note: dto.note ?? null,
        },
        { source: 'RECEIPT', sourceId: locked.id },
      );

      await tx
        .update(receiptScans)
        .set({
          status: 'CONFIRMED',
          expenseId,
          resolvedAt: sql`greatest(clock_timestamp(), ${receiptScans.createdAt})`,
        })
        .where(eq(receiptScans.id, locked.id));

      await tx
        .update(messages)
        .set({
          type: 'EXPENSE_CARD',
          expenseId,
        })
        .where(eq(messages.id, locked.messageId));

      return { expenseId, messageId: locked.messageId };
    });

    const expense = await this.expenses.get(member, expenseId);
    await this.expenses.notifyCreated(member, expense);
    this.chatEvents.publish('expense:created', {
      roomId: member.roomId,
      expenseId,
      messageId,
      receiptId,
      expense: {
        id: expense.id,
        title: expense.title,
        amount: expense.amount,
        payerName: expense.payer.displayName,
      },
    });

    return {
      receiptId,
      status: 'CONFIRMED',
      expense,
    };
  }

  async cancel(
    userId: string,
    id: string,
  ): Promise<CancelReceiptResponseDto> {
    const receiptId = id.toLowerCase();
    const [found] = await this.db
      .select({ roomId: receiptScans.roomId })
      .from(receiptScans)
      .where(eq(receiptScans.id, receiptId));
    if (!found) {
      throw new NotFoundException('Receipt not found');
    }

    const member = await this.memberships.findActiveMember(found.roomId, userId);
    if (!member) {
      throw new ForbiddenException('Active room membership is required');
    }

    const resolvedAt = await this.db.transaction(async (tx) => {
      const [locked] = await tx
        .select({
          id: receiptScans.id,
          status: receiptScans.status,
          senderMemberId: messages.senderMemberId,
        })
        .from(receiptScans)
        .innerJoin(messages, eq(messages.id, receiptScans.messageId))
        .where(eq(receiptScans.id, receiptId))
        .for('update', { of: receiptScans });
      if (!locked) {
        throw new NotFoundException('Receipt not found');
      }
      if (locked.senderMemberId !== member.id) {
        throw new ForbiddenException('Only the sender can cancel this receipt');
      }
      if (locked.status !== 'DRAFT') {
        throw new ConflictException('Receipt already resolved');
      }

      const [updated] = await tx
        .update(receiptScans)
        .set({
          status: 'CANCELLED',
          resolvedAt: sql`greatest(clock_timestamp(), ${receiptScans.createdAt})`,
        })
        .where(eq(receiptScans.id, locked.id))
        .returning({ resolvedAt: receiptScans.resolvedAt });
      return updated.resolvedAt!;
    });

    return {
      id: receiptId,
      status: 'CANCELLED',
      resolvedAt,
    };
  }

  private async findDuplicate(
    tx: Transaction,
    roomId: string,
    sha256: string,
    parsed: { total: number; date: string | null; store: string | null },
  ): Promise<ReceiptDuplicateDto | undefined> {
    const receiptFile = alias(files, 'expense_receipt_file');
    const scanFile = alias(files, 'scan_receipt_file');
    const [hashMatch] = await tx
      .select({
        expenseId: expenses.id,
        amount: expenses.amount,
        date: expenses.spentOn,
      })
      .from(expenses)
      .leftJoin(receiptFile, eq(receiptFile.id, expenses.receiptFileId))
      .leftJoin(
        receiptScans,
        and(
          eq(receiptScans.expenseId, expenses.id),
          eq(receiptScans.status, 'CONFIRMED'),
        ),
      )
      .leftJoin(scanFile, eq(scanFile.id, receiptScans.fileId))
      .where(
        and(
          eq(expenses.roomId, roomId),
          isNull(expenses.deletedAt),
          or(eq(receiptFile.sha256, sha256), eq(scanFile.sha256, sha256)),
        ),
      )
      .orderBy(desc(expenses.createdAt), desc(expenses.id))
      .limit(1);
    if (hashMatch) return hashMatch;

    if (!parsed.date || !parsed.store) return undefined;

    const normalizedStore = parsed.store.trim().toLowerCase();
    const [metaMatch] = await tx
      .select({
        expenseId: expenses.id,
        amount: expenses.amount,
        date: expenses.spentOn,
      })
      .from(expenses)
      .leftJoin(
        receiptScans,
        and(
          eq(receiptScans.expenseId, expenses.id),
          eq(receiptScans.status, 'CONFIRMED'),
        ),
      )
      .where(
        and(
          eq(expenses.roomId, roomId),
          isNull(expenses.deletedAt),
          eq(expenses.amount, parsed.total),
          eq(expenses.spentOn, parsed.date),
          sql`${expenses.createdAt} >= now() - interval '7 days'`,
          or(
            sql`lower(btrim(${receiptScans.store})) = ${normalizedStore}`,
            sql`lower(btrim(${expenses.title})) = ${normalizedStore}`,
          ),
        ),
      )
      .orderBy(desc(expenses.createdAt), desc(expenses.id))
      .limit(1);
    return metaMatch;
  }
}

function normalizeConfidence(value: unknown): ReceiptConfidence {
  if (typeof value !== 'object' || value === null || Array.isArray(value)) {
    return { total: 0, date: 0, store: 0, category: 0 };
  }
  const obj = value as Record<string, unknown>;
  return {
    total: clamp01(obj.total),
    date: clamp01(obj.date),
    store: clamp01(obj.store),
    category: clamp01(obj.category),
  };
}

function clamp01(value: unknown): number {
  if (typeof value !== 'number' || !Number.isFinite(value)) return 0;
  return Math.min(1, Math.max(0, value));
}
