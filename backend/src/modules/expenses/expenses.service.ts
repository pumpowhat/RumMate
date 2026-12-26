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
import { and, asc, desc, eq, inArray, isNull, sql } from 'drizzle-orm';
import type { CursorPage } from '../../common/dto/cursor-page.dto.js';
import type { RoomMembership } from '../../common/guards/access.types.js';
import type { Database, Transaction } from '../../database/database.types.js';
import {
  expenseSplits,
  expenses,
  files,
  issues,
  memberBalances,
  meterReadings,
  roomMembers,
  shoppingItems,
  users,
} from '../../database/schema/index.js';
import { formatVnd } from '../notifications/format.js';
import { FileUrlSigner } from '../files/file-url-signer.js';
import { NotificationsService } from '../notifications/notifications.service.js';
import {
  currentLocalDate,
  dayNumber,
  type DateRange,
} from '../stays/stay-days.js';
import { StaysService } from '../stays/stays.service.js';
import { balanceChanges, type ExpenseEffect } from './balance-effect.js';
import type {
  CreateExpenseDto,
  ExpenseDetailDto,
  ExpenseSource,
  ExpenseSummaryDto,
  ListExpensesQueryDto,
  UpdateExpenseDto,
} from './dto/expense.dto.js';
import type {
  PreviewSplitDto,
  PreviewSplitResponseDto,
} from './dto/preview-split.dto.js';
import { decodeLedgerCursor, encodeLedgerCursor } from './ledger-cursor.js';
import {
  checkMembers,
  SplitError,
  SplitService,
  type SplitMember,
  type SplitShare,
} from './split.service.js';

/** Longest stay period a DAYS split accepts. */
export const MAX_STAY_PERIOD_DAYS = 366;

/** The fields that decide a split; PATCH sends them together. */
type SplitInput = Pick<
  PreviewSplitDto,
  'amount' | 'splitMode' | 'members' | 'stayFrom' | 'stayTo'
>;
const SPLIT_FIELDS = [
  'amount',
  'splitMode',
  'members',
  'stayFrom',
  'stayTo',
] as const;
const REQUIRED_SPLIT_FIELDS = ['amount', 'splitMode', 'members'] as const;

type Db = Database | Transaction;

function unprocessable(field: string, message: string) {
  return new UnprocessableEntityException({
    message,
    details: [{ field, message }],
  });
}

const leftMemberConflict = () =>
  new ConflictException(
    'This expense involves a member who is no longer in the room',
  );

@Injectable()
export class ExpensesService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(StaysService) private readonly stays: StaysService,
    @Inject(SplitService) private readonly splitter: SplitService,
    @Inject(NotificationsService)
    private readonly notifications: NotificationsService,
    @Inject(FileUrlSigner) private readonly fileUrls: FileUrlSigner,
  ) {}

  /**
   * Computes the shares of an expense without saving anything, so the app
   * can show them before the expense is recorded (README §7.2, F12).
   */
  async previewSplit(
    roomId: string,
    dto: PreviewSplitDto,
  ): Promise<PreviewSplitResponseDto> {
    return {
      amount: dto.amount,
      splitMode: dto.splitMode,
      shares: await this.computeShares(roomId, dto),
    };
  }

  /**
   * Records an expense with its splits and moves the balances of the payer
   * and split members, all in one transaction (README §6.2, §7.4).
   */
  async create(
    member: RoomMembership,
    dto: CreateExpenseDto,
  ): Promise<ExpenseDetailDto> {
    const id = await this.db.transaction((tx) =>
      this.createInTransaction(tx, member, dto),
    );
    const expense = await this.get(member, id);
    await this.notifyCreated(member, expense);
    return expense;
  }

  /**
   * Tells the payer and everyone with a share that the expense was recorded,
   * each with their own share. Call after the creating transaction commits.
   * `actor` is not notified; pass null when a job recorded it.
   */
  async notifyCreated(actor: RoomMembership | null, expense: ExpenseDetailDto) {
    const bodies = new Map<string, string[]>();
    const add = (memberId: string, body: string) =>
      bodies.set(body, [...(bodies.get(body) ?? []), memberId]);
    for (const split of expense.splits) {
      if (split.share <= 0 || split.memberId === expense.payer.memberId)
        continue;
      add(
        split.memberId,
        `${expense.payer.displayName} đã trả ${formatVnd(expense.amount)}. Phần của bạn: ${formatVnd(split.share)}`,
      );
    }
    add(
      expense.payer.memberId,
      `Bạn là người trả ${formatVnd(expense.amount)}`,
    );
    for (const [body, memberIds] of bodies) {
      await this.notifications.notifyMembers(memberIds, {
        roomId: expense.roomId,
        type: 'expense.created',
        title: `Khoản chi mới: ${expense.title}`,
        body,
        data: { expenseId: expense.id },
        actorUserId: actor?.userId,
      });
    }
  }

  /**
   * Records an expense with its splits and updates member balances inside an
   * existing transaction, so callers (e.g., F13 receipt confirmation) can link
   * the expense atomically with their own state transition.
   */
  async createInTransaction(
    tx: Transaction,
    member: RoomMembership,
    dto: CreateExpenseDto,
    origin?: { source: Exclude<ExpenseSource, 'MANUAL'>; sourceId: string },
  ): Promise<string> {
    checkSpentOn(dto.spentOn);
    const payerMemberId = (dto.payerMemberId ?? member.id).toLowerCase();
    const shares = await this.computeShares(member.roomId, dto, tx);
    const after = { payerMemberId, amount: dto.amount, splits: shares };
    const changes = balanceChanges(null, after);
    const locked = await lockBalances(tx, member.roomId, [...changes.keys()]);
    await this.requireActive(tx, member.roomId, changes, locked, {
      payerMemberId,
      splits: shares,
    });
    if (dto.receiptFileId) {
      await requireRoomFile(tx, member.roomId, dto.receiptFileId);
    }

    const [row] = await tx
      .insert(expenses)
      .values({
        roomId: member.roomId,
        payerMemberId,
        createdByMemberId: member.id,
        title: dto.title,
        amount: dto.amount,
        category: dto.category ?? 'OTHER',
        spentOn: dto.spentOn,
        splitMode: dto.splitMode,
        stayFrom: dto.stayFrom ?? null,
        stayTo: dto.stayTo ?? null,
        source: origin?.source ?? 'MANUAL',
        sourceId: origin?.sourceId?.toLowerCase() ?? null,
        receiptFileId: dto.receiptFileId?.toLowerCase() ?? null,
        note: dto.note ?? null,
      })
      .returning({ id: expenses.id });
    await insertSplits(tx, member.roomId, row.id, shares);
    await applyBalanceChanges(tx, changes);
    return row.id;
  }

  /** The room's live expenses, newest purchase first (README §6.2 ledger). */
  async list(
    member: RoomMembership,
    query: ListExpensesQueryDto,
  ): Promise<CursorPage<ExpenseSummaryDto>> {
    const cursor = query.cursor ? decodeLedgerCursor(query.cursor) : undefined;
    const rows = await this.db
      .select({
        ...summaryFields,
        myShare: sql<number>`coalesce(${expenseSplits.share}, 0)`.mapWith(
          Number,
        ),
      })
      .from(expenses)
      .innerJoin(roomMembers, eq(roomMembers.id, expenses.payerMemberId))
      .innerJoin(users, eq(users.id, roomMembers.userId))
      .leftJoin(
        expenseSplits,
        and(
          eq(expenseSplits.expenseId, expenses.id),
          eq(expenseSplits.memberId, member.id),
        ),
      )
      .where(
        and(
          eq(expenses.roomId, member.roomId),
          isNull(expenses.deletedAt),
          query.category ? eq(expenses.category, query.category) : undefined,
          cursor
            ? sql`(${expenses.spentOn}, ${expenses.createdAt}, ${expenses.id}) < (${cursor.spentOn}::date, ${cursor.createdAt}::timestamptz, ${cursor.id}::uuid)`
            : undefined,
        ),
      )
      .orderBy(
        desc(expenses.spentOn),
        desc(expenses.createdAt),
        desc(expenses.id),
      )
      .limit(query.limit + 1);

    const items = rows
      .slice(0, query.limit)
      .map((row) => toSummary(row, this.fileUrls));
    const last = items.at(-1);
    return {
      items,
      nextCursor:
        rows.length > query.limit && last
          ? encodeLedgerCursor({
              spentOn: last.spentOn,
              createdAt: last.createdAt.toISOString(),
              id: last.id,
            })
          : null,
    };
  }

  /** One live expense of the room with every member's share. */
  async get(member: RoomMembership, id: string): Promise<ExpenseDetailDto> {
    const [row] = await this.db
      .select({
        ...summaryFields,
        roomId: expenses.roomId,
        createdByMemberId: expenses.createdByMemberId,
        stayFrom: expenses.stayFrom,
        stayTo: expenses.stayTo,
        note: expenses.note,
        updatedAt: expenses.updatedAt,
      })
      .from(expenses)
      .innerJoin(roomMembers, eq(roomMembers.id, expenses.payerMemberId))
      .innerJoin(users, eq(users.id, roomMembers.userId))
      .where(
        and(
          eq(expenses.roomId, member.roomId),
          eq(expenses.id, id),
          isNull(expenses.deletedAt),
        ),
      );
    if (!row) throw new NotFoundException('Expense not found');

    const splits = await this.db
      .select({
        memberId: expenseSplits.memberId,
        displayName: users.displayName,
        avatarUrl: users.avatarUrl,
        avatarFileId: users.avatarFileId,
        share: expenseSplits.share,
        weight: expenseSplits.weight,
      })
      .from(expenseSplits)
      .innerJoin(roomMembers, eq(roomMembers.id, expenseSplits.memberId))
      .innerJoin(users, eq(users.id, roomMembers.userId))
      .where(eq(expenseSplits.expenseId, id))
      .orderBy(desc(expenseSplits.share), asc(users.displayName));

    const { roomId, createdByMemberId, stayFrom, stayTo, note, updatedAt } =
      row;
    return {
      ...toSummary(
        {
          ...row,
          myShare: splits.find((s) => s.memberId === member.id)?.share ?? 0,
        },
        this.fileUrls,
      ),
      roomId,
      createdByMemberId,
      stayFrom,
      stayTo,
      note,
      updatedAt,
      splits: splits.map(({ avatarFileId, avatarUrl, weight, ...s }) => ({
        ...s,
        avatarUrl: this.fileUrls.resolveAvatarUrl(avatarFileId, avatarUrl),
        weight: weight === null ? null : Number(weight),
      })),
    };
  }

  /**
   * Edits an expense. A new split replaces the old one; the old effect on
   * balances is reversed and the new one applied in the same transaction.
   */
  async update(
    member: RoomMembership,
    id: string,
    dto: UpdateExpenseDto,
  ): Promise<ExpenseDetailDto> {
    const resplit = SPLIT_FIELDS.some((f) => dto[f] !== undefined);
    if (resplit) {
      const missing = REQUIRED_SPLIT_FIELDS.filter((f) => dto[f] === undefined);
      if (missing.length > 0) {
        throw new BadRequestException({
          message: 'amount, splitMode and members must be sent together',
          details: missing.map((field) => ({
            field,
            message: `${field} is required when changing the split`,
          })),
        });
      }
    }
    if (dto.spentOn !== undefined) checkSpentOn(dto.spentOn);

    await this.db.transaction(async (tx) => {
      const existing = await lockOwnExpense(tx, member, id);
      if (
        existing.source === 'UTILITY' &&
        dto.amount !== undefined &&
        dto.amount !== existing.amount
      ) {
        // The amount comes from the meter reading; fix the reading instead.
        throw new UnprocessableEntityException(
          'A utility expense keeps the amount of its meter reading',
        );
      }
      const oldSplits = await tx
        .select({
          memberId: expenseSplits.memberId,
          share: expenseSplits.share,
        })
        .from(expenseSplits)
        .where(eq(expenseSplits.expenseId, id));
      const before: ExpenseEffect = { ...existing, splits: oldSplits };

      const shares = resplit
        ? await this.computeShares(member.roomId, dto as SplitInput, tx)
        : null;
      const after: ExpenseEffect = {
        payerMemberId:
          dto.payerMemberId?.toLowerCase() ?? existing.payerMemberId,
        amount: dto.amount ?? existing.amount,
        splits: shares ?? oldSplits,
      };
      const changes = balanceChanges(before, after);
      const locked = await lockBalances(tx, member.roomId, [...changes.keys()]);
      await this.requireActive(tx, member.roomId, changes, locked, {
        payerMemberId: dto.payerMemberId && after.payerMemberId,
        splits: shares,
      });
      if (dto.receiptFileId) {
        await requireRoomFile(tx, member.roomId, dto.receiptFileId);
      }

      await tx
        .update(expenses)
        .set({
          title: dto.title,
          category: dto.category,
          spentOn: dto.spentOn,
          payerMemberId: after.payerMemberId,
          receiptFileId:
            dto.receiptFileId === undefined
              ? undefined
              : (dto.receiptFileId?.toLowerCase() ?? null),
          note: dto.note,
          ...(resplit && {
            amount: dto.amount,
            splitMode: dto.splitMode,
            stayFrom: dto.stayFrom ?? null,
            stayTo: dto.stayTo ?? null,
          }),
        })
        .where(eq(expenses.id, id));
      if (shares) {
        await tx.delete(expenseSplits).where(eq(expenseSplits.expenseId, id));
        await insertSplits(tx, member.roomId, id, shares);
      }
      await applyBalanceChanges(tx, changes);
    });
    return this.get(member, id);
  }

  /**
   * Hides an expense and reverses its effect on balances. The splits stay
   * for history (README §6.2).
   */
  async remove(member: RoomMembership, id: string): Promise<void> {
    await this.db.transaction(async (tx) => {
      const existing = await lockOwnExpense(tx, member, id);
      const splits = await tx
        .select({
          memberId: expenseSplits.memberId,
          share: expenseSplits.share,
        })
        .from(expenseSplits)
        .where(eq(expenseSplits.expenseId, id));
      const before: ExpenseEffect = { ...existing, splits };
      const changes = balanceChanges(before, null);
      const locked = await lockBalances(tx, member.roomId, [...changes.keys()]);
      await this.requireActive(tx, member.roomId, changes, locked);

      await tx
        .update(expenses)
        .set({ deletedAt: new Date() })
        .where(eq(expenses.id, id));
      if (existing.source === 'UTILITY') {
        // The reading goes back to "not billed" and can be converted again.
        await tx
          .update(meterReadings)
          .set({ expenseId: null })
          .where(eq(meterReadings.expenseId, id));
      } else if (existing.source === 'ISSUE') {
        // The issue goes back to having no repair expense so one can be recorded again.
        await tx
          .update(issues)
          .set({ repairExpenseId: null, updatedAt: new Date() })
          .where(eq(issues.repairExpenseId, id));
      } else if (existing.source === 'SHOPPING') {
        // The shopping item goes back to having no expense so one can be recorded again.
        await tx
          .update(shoppingItems)
          .set({ expenseId: null })
          .where(eq(shoppingItems.expenseId, id));
      }
      await applyBalanceChanges(tx, changes);
    });
  }

  /**
   * Shares for a split input. Split members must be active members of the
   * room; DAYS counts each one's days present in stayFrom–stayTo (§7.2).
   */
  private async computeShares(
    roomId: string,
    dto: SplitInput,
    db: Db = this.db,
  ): Promise<SplitShare[]> {
    checkMembers(dto.members);
    const period = stayPeriod(dto);
    const ids = dto.members.map((m) => m.memberId.toLowerCase());
    const stayStarts = await this.stays.activeStayStarts(roomId, ids, db);
    const outsiders = ids.flatMap((id, i) => (stayStarts.has(id) ? [] : [i]));
    if (outsiders.length > 0) {
      throw new SplitError(
        outsiders.map((i) => ({
          field: `members.${i}.memberId`,
          message: 'memberId is not an active member of this room',
        })),
      );
    }

    let members: SplitMember[] = dto.members.map((m, i) => ({
      memberId: ids[i],
      weight: m.weight,
    }));
    if (period) {
      const days = await this.stays.presentDaysByMember(
        roomId,
        stayStarts,
        period,
      );
      members = ids.map((id) => ({ memberId: id, weight: days.get(id) ?? 0 }));
    }
    return this.splitter.split(dto.amount, dto.splitMode, members);
  }

  /**
   * Run after locking the balances, so no member can leave in between: a
   * leave approval holds the leaving member's balance lock (README §6.1).
   * A newly chosen payer or split member must be active (422). Any other
   * member whose balance would change must be active too, since changing
   * the balance of a member who left reopens their settled account (409).
   */
  private async requireActive(
    tx: Transaction,
    roomId: string,
    changes: Map<string, number>,
    locked: Set<string>,
    chosen: { payerMemberId?: string; splits?: SplitShare[] | null } = {},
  ): Promise<void> {
    const active = await this.stays.activeStayStarts(
      roomId,
      [...changes.keys()],
      tx,
    );
    const { payerMemberId, splits } = chosen;
    if (payerMemberId && !active.has(payerMemberId)) {
      throw unprocessable(
        'payerMemberId',
        'payerMemberId is not an active member of this room',
      );
    }
    const index = splits?.findIndex((s) => !active.has(s.memberId)) ?? -1;
    if (index >= 0) {
      throw new SplitError([
        {
          field: `members.${index}.memberId`,
          message: 'memberId is not an active member of this room',
        },
      ]);
    }
    for (const [memberId, delta] of changes) {
      if (delta !== 0 && !active.has(memberId)) throw leftMemberConflict();
    }
    const unlocked = [...active.keys()].filter((id) => !locked.has(id));
    if (unlocked.length > 0) {
      // Every membership gets its balance row when it is created (§6.2).
      throw new Error(`Missing member_balances rows: ${unlocked.join(', ')}`);
    }
  }
}

const summaryFields = {
  id: expenses.id,
  title: expenses.title,
  amount: expenses.amount,
  category: expenses.category,
  spentOn: expenses.spentOn,
  splitMode: expenses.splitMode,
  source: expenses.source,
  receiptFileId: expenses.receiptFileId,
  createdAt: expenses.createdAt,
  payerMemberId: expenses.payerMemberId,
  payerName: users.displayName,
  payerAvatarUrl: users.avatarUrl,
  payerAvatarFileId: users.avatarFileId,
};

interface SummaryRow {
  id: string;
  title: string;
  amount: number;
  category: ExpenseSummaryDto['category'];
  spentOn: string;
  splitMode: ExpenseSummaryDto['splitMode'];
  source: ExpenseSummaryDto['source'];
  receiptFileId: string | null;
  createdAt: Date;
  payerMemberId: string;
  payerName: string;
  payerAvatarUrl: string | null;
  payerAvatarFileId: string | null;
  myShare: number;
}

function toSummary(row: SummaryRow, fileUrls: FileUrlSigner) {
  return {
    id: row.id,
    title: row.title,
    amount: row.amount,
    category: row.category,
    spentOn: row.spentOn,
    splitMode: row.splitMode,
    source: row.source,
    payer: {
      memberId: row.payerMemberId,
      displayName: row.payerName,
      avatarUrl: fileUrls.resolveAvatarUrl(
        row.payerAvatarFileId,
        row.payerAvatarUrl,
      ),
    },
    myShare: row.myShare,
    receiptFileId: row.receiptFileId,
    createdAt: row.createdAt,
  };
}

/** A purchase cannot be dated after today (Asia/Ho_Chi_Minh). */
function checkSpentOn(spentOn: string): void {
  if (spentOn > currentLocalDate()) {
    throw unprocessable('spentOn', 'spentOn cannot be later than today');
  }
}

/** The stay period of a DAYS split; other modes must not send one. */
function stayPeriod(dto: SplitInput): DateRange | null {
  const { splitMode, stayFrom, stayTo } = dto;
  if (splitMode !== 'DAYS') {
    if (stayFrom !== undefined || stayTo !== undefined) {
      throw new SplitError([
        {
          field: stayFrom !== undefined ? 'stayFrom' : 'stayTo',
          message: 'stayFrom and stayTo are only used with the DAYS split mode',
        },
      ]);
    }
    return null;
  }
  if (stayFrom === undefined || stayTo === undefined) {
    throw new SplitError([
      {
        field: stayFrom === undefined ? 'stayFrom' : 'stayTo',
        message: 'stayFrom and stayTo are required to split by days of stay',
      },
    ]);
  }
  const length = dayNumber(stayTo) - dayNumber(stayFrom) + 1;
  if (length < 1 || length > MAX_STAY_PERIOD_DAYS) {
    throw new SplitError([
      {
        field: 'stayTo',
        message: `stayTo must be on or after stayFrom, at most ${MAX_STAY_PERIOD_DAYS} days later`,
      },
    ]);
  }
  return { from: stayFrom, to: stayTo };
}

/**
 * Locks a live expense of the caller's room for an edit or delete. Only the
 * member who recorded it, or the owner, may change it (README §7.6).
 */
async function lockOwnExpense(
  tx: Transaction,
  member: RoomMembership,
  id: string,
) {
  const [row] = await tx
    .select({
      payerMemberId: expenses.payerMemberId,
      amount: expenses.amount,
      source: expenses.source,
      createdByMemberId: expenses.createdByMemberId,
    })
    .from(expenses)
    .where(
      and(
        eq(expenses.roomId, member.roomId),
        eq(expenses.id, id),
        isNull(expenses.deletedAt),
      ),
    )
    .for('update');
  if (!row) throw new NotFoundException('Expense not found');
  if (row.createdByMemberId !== member.id && member.role !== 'OWNER') {
    throw new ForbiddenException(
      'Only the member who recorded this expense or the room owner can change it',
    );
  }
  return {
    payerMemberId: row.payerMemberId,
    amount: row.amount,
    source: row.source,
  };
}

/**
 * Locks the balance rows of `memberIds` in `member_id` order, so two
 * expenses recorded at once cannot deadlock (README §7.4). Returns the IDs
 * that have a row in this room.
 */
async function lockBalances(
  tx: Transaction,
  roomId: string,
  memberIds: string[],
): Promise<Set<string>> {
  if (memberIds.length === 0) return new Set();
  const rows = await tx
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
  return new Set(rows.map((r) => r.memberId));
}

async function applyBalanceChanges(
  tx: Transaction,
  changes: Map<string, number>,
): Promise<void> {
  const ids = [...changes.keys()].sort();
  for (const memberId of ids) {
    const delta = changes.get(memberId)!;
    if (delta === 0) continue;
    await tx
      .update(memberBalances)
      .set({
        net: sql`${memberBalances.net} + ${delta}`,
        updatedAt: new Date(),
      })
      .where(eq(memberBalances.memberId, memberId));
  }
}

function insertSplits(
  tx: Transaction,
  roomId: string,
  expenseId: string,
  shares: SplitShare[],
) {
  return tx.insert(expenseSplits).values(
    shares.map((s) => ({
      expenseId,
      roomId,
      memberId: s.memberId,
      share: s.share,
      weight: s.weight === null ? null : String(s.weight),
    })),
  );
}

/** The receipt photo must be a file uploaded to this room (POST /files). */
async function requireRoomFile(
  tx: Transaction,
  roomId: string,
  fileId: string,
): Promise<void> {
  const [file] = await tx
    .select({ id: files.id })
    .from(files)
    .where(and(eq(files.id, fileId), eq(files.roomId, roomId)));
  if (!file) {
    throw unprocessable(
      'receiptFileId',
      'receiptFileId must be a file uploaded to this room',
    );
  }
}
