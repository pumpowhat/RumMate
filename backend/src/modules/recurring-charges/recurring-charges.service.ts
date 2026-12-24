import {
  BadRequestException,
  ConflictException,
  ForbiddenException,
  HttpException,
  Inject,
  Injectable,
  Logger,
  NotFoundException,
  UnprocessableEntityException,
} from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import {
  and,
  asc,
  desc,
  eq,
  gt,
  inArray,
  isNull,
  lte,
  max,
  min,
  sql,
} from 'drizzle-orm';
import type { RoomMembership } from '../../common/guards/access.types.js';
import type { Database, Transaction } from '../../database/database.types.js';
import {
  chargePeriods,
  expenses,
  expenseSplits,
  payments,
  recurringCharges,
  recurringChargeShares,
  roomMembers,
  rooms,
  users,
} from '../../database/schema/index.js';
import { addDays } from '../chores/rotation-schedule.js';
import type { SplitMemberDto } from '../expenses/dto/preview-split.dto.js';
import { ExpensesService } from '../expenses/expenses.service.js';
import { SplitService } from '../expenses/split.service.js';
import { FileUrlSigner } from '../files/file-url-signer.js';
import { formatVnd } from '../notifications/format.js';
import { NotificationsService } from '../notifications/notifications.service.js';
import { currentLocalDate } from '../stays/stay-days.js';
import {
  nextPeriod,
  periodAt,
  periodRange,
  periodsDueBy,
  periodTitle,
} from './charge-schedule.js';
import type {
  ChargeMemberDto,
  ChargePeriodDto,
  CreateRecurringChargeDto,
  RecurringChargeDto,
  RecurringChargeListDto,
  UpdateRecurringChargeDto,
} from './recurring-charges.dto.js';

type Db = Database | Transaction;
type Charge = typeof recurringCharges.$inferSelect;
type Period = typeof chargePeriods.$inferSelect;

/** How far ahead a charge may start. */
const MAX_START_DAYS_AHEAD = 366;

/** The fields that decide how a charge is split and who pays it. */
type SplitSettings = Pick<
  Charge,
  'amount' | 'splitMode' | 'allMembers' | 'payerMemberId'
> & { members: SplitMemberDto[] };

function unprocessable(field: string, message: string) {
  return new UnprocessableEntityException({
    message,
    details: [{ field, message }],
  });
}

function checkDates(
  { startsOn, endsOn }: { startsOn?: string; endsOn?: string | null },
  today: string,
) {
  if (startsOn !== undefined) {
    if (startsOn < today)
      throw unprocessable('startsOn', 'startsOn cannot be before today');
    if (startsOn > addDays(today, MAX_START_DAYS_AHEAD))
      throw unprocessable(
        'startsOn',
        `startsOn can be at most ${MAX_START_DAYS_AHEAD} days from today`,
      );
  }
  if (endsOn && endsOn < today)
    throw unprocessable('endsOn', 'endsOn cannot be before today');
}

function checkRule({
  cycle,
  dueDay,
  startsOn,
  endsOn,
}: Pick<Charge, 'cycle' | 'dueDay' | 'startsOn' | 'endsOn'>) {
  if (cycle === 'WEEKLY' && dueDay > 7) {
    const message =
      'dueDay must be 1 (Monday) to 7 (Sunday) for a weekly charge';
    throw new BadRequestException({
      message,
      details: [{ field: 'dueDay', message }],
    });
  }
  if (endsOn && endsOn < startsOn)
    throw unprocessable('endsOn', 'endsOn cannot be before startsOn');
}

/** `05/12` */
function dayMonth(date: string) {
  const [, month, day] = date.split('-');
  return `${day}/${month}`;
}

/**
 * Recurring charges (F14): the owner sets one up, and each period becomes a
 * normal expense on its due date, so balances and payments work as in F12.
 */
@Injectable()
export class RecurringChargesService {
  private readonly logger = new Logger(RecurringChargesService.name);

  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(ExpensesService) private readonly expenses: ExpensesService,
    @Inject(SplitService) private readonly splitter: SplitService,
    @Inject(NotificationsService)
    private readonly notifications: NotificationsService,
    @Inject(FileUrlSigner) private readonly fileUrls: FileUrlSigner,
  ) {}

  async list(member: RoomMembership): Promise<RecurringChargeListDto> {
    return {
      items: await this.load(member.roomId),
      canManage: member.role === 'OWNER',
    };
  }

  async create(
    member: RoomMembership,
    dto: CreateRecurringChargeDto,
  ): Promise<RecurringChargeDto> {
    const today = currentLocalDate();
    checkDates(dto, today);
    const id = await this.db.transaction(async (tx) => {
      await this.lockRoom(tx, member);
      const split = await this.checkSplit(tx, member.roomId, {
        amount: dto.amount,
        splitMode: dto.splitMode,
        allMembers: dto.allMembers ?? dto.members === undefined,
        payerMemberId: dto.payerMemberId,
        members: dto.members ?? [],
      });
      const values = {
        roomId: member.roomId,
        createdByMemberId: member.id,
        payerMemberId: split.payerMemberId,
        name: dto.name,
        amount: dto.amount,
        category: dto.category,
        cycle: dto.cycle,
        dueDay: dto.dueDay,
        remindDaysBefore: dto.remindDaysBefore,
        splitMode: dto.splitMode,
        allMembers: split.allMembers,
        startsOn: dto.startsOn ?? today,
        endsOn: dto.endsOn ?? null,
      };
      checkRule(values);
      const [row] = await tx
        .insert(recurringCharges)
        .values(values)
        .returning({ id: recurringCharges.id });
      await this.saveShares(tx, member.roomId, row.id, split.members);
      return row.id;
    });
    return this.afterChange(member.roomId, id);
  }

  /** Changes apply to the periods that have no expense yet. */
  async update(
    member: RoomMembership,
    id: string,
    dto: UpdateRecurringChargeDto,
  ): Promise<RecurringChargeDto> {
    const today = currentLocalDate();
    await this.db.transaction(async (tx) => {
      const current = await this.lockCharge(tx, member, id);
      checkDates(
        {
          startsOn:
            dto.startsOn === current.startsOn ? undefined : dto.startsOn,
          endsOn: dto.endsOn === current.endsOn ? undefined : dto.endsOn,
        },
        today,
      );

      const { members, ...fields } = dto;
      const next = { ...current };
      for (const [key, value] of Object.entries(fields))
        if (value !== undefined) Object.assign(next, { [key]: value });
      if (members && dto.allMembers === undefined) next.allMembers = false;
      checkRule(next);

      const resplit =
        members !== undefined ||
        next.amount !== current.amount ||
        next.splitMode !== current.splitMode ||
        next.allMembers !== current.allMembers ||
        next.payerMemberId.toLowerCase() !== current.payerMemberId;
      if (resplit) {
        const split = await this.checkSplit(tx, member.roomId, {
          ...next,
          members:
            members ??
            (next.allMembers ? [] : await this.shares(tx, current.id)),
        });
        next.payerMemberId = split.payerMemberId;
        await this.saveShares(tx, member.roomId, id, split.members);
      }

      const rescheduled =
        next.cycle !== current.cycle ||
        next.dueDay !== current.dueDay ||
        next.startsOn !== current.startsOn ||
        next.endsOn !== current.endsOn;
      if (rescheduled) {
        next.resumedOn = await this.reschedule(tx, current, next, today);
      }
      const { createdAt: _, updatedAt: __, ...values } = next;
      await tx
        .update(recurringCharges)
        .set(values)
        .where(eq(recurringCharges.id, id));
    });
    return this.afterChange(member.roomId, id);
  }

  /** No new period until resumed; one that is not due yet is dropped. */
  async pause(member: RoomMembership, id: string): Promise<RecurringChargeDto> {
    await this.db.transaction(async (tx) => {
      await this.lockCharge(tx, member, id);
      await this.dropUpcoming(tx, id, currentLocalDate());
      await tx
        .update(recurringCharges)
        .set({ status: 'PAUSED' })
        .where(eq(recurringCharges.id, id));
    });
    return this.get(member.roomId, id);
  }

  /**
   * Periods that were due during the pause are skipped. One that was created
   * but could not be posted, e.g. because the payer left, is posted now.
   */
  async resume(
    member: RoomMembership,
    id: string,
  ): Promise<RecurringChargeDto> {
    await this.db.transaction(async (tx) => {
      const charge = await this.lockCharge(tx, member, id);
      if (charge.status === 'ACTIVE') return;
      await this.checkSplit(tx, member.roomId, {
        ...charge,
        members: await this.shares(tx, id),
      });
      await tx
        .update(recurringCharges)
        .set({ status: 'ACTIVE', resumedOn: currentLocalDate() })
        .where(eq(recurringCharges.id, id));
    });
    return this.afterChange(member.roomId, id);
  }

  /** Final: the charge and its past periods stay as history. */
  async end(member: RoomMembership, id: string): Promise<RecurringChargeDto> {
    await this.db.transaction(async (tx) => {
      await this.lockCharge(tx, member, id);
      await this.dropUpcoming(tx, id, currentLocalDate());
      await tx
        .update(recurringCharges)
        .set({ status: 'ENDED' })
        .where(eq(recurringCharges.id, id));
    });
    return this.get(member.roomId, id);
  }

  /** The created periods, latest due date first, with who still has to pay. */
  async periods(
    member: RoomMembership,
    limit: number,
  ): Promise<ChargePeriodDto[]> {
    const rows = await this.db
      .select({
        id: chargePeriods.id,
        chargeId: chargePeriods.chargeId,
        periodStart: chargePeriods.periodStart,
        dueOn: chargePeriods.dueOn,
        name: recurringCharges.name,
        cycle: recurringCharges.cycle,
        chargeAmount: recurringCharges.amount,
        expenseId: expenses.id,
        expenseTitle: expenses.title,
        expenseAmount: expenses.amount,
        deletedAt: expenses.deletedAt,
        // A partial payment still counts as outstanding (README §6.2).
        outstanding: sql<number>`(
          select count(*) from ${expenseSplits}
          where ${expenseSplits.expenseId} = ${expenses.id}
            and ${expenseSplits.memberId} <> ${expenses.payerMemberId}
            and ${expenseSplits.share} > 0
            and ${expenseSplits.share} > (
              select coalesce(sum(${payments.amount}), 0) from ${payments}
              where ${payments.expenseId} = ${expenses.id}
                and ${payments.status} = 'CONFIRMED'
                and ${payments.fromMemberId} = ${expenseSplits.memberId}
                and ${payments.toMemberId} = ${expenses.payerMemberId}
            )
        )`.mapWith(Number),
      })
      .from(chargePeriods)
      .innerJoin(
        recurringCharges,
        eq(recurringCharges.id, chargePeriods.chargeId),
      )
      .leftJoin(expenses, eq(expenses.id, chargePeriods.expenseId))
      .where(eq(chargePeriods.roomId, member.roomId))
      .orderBy(desc(chargePeriods.dueOn), desc(chargePeriods.id))
      .limit(limit);
    return rows.map((row) => {
      const live = row.expenseId !== null && row.deletedAt === null;
      return {
        id: row.id,
        chargeId: row.chargeId,
        title:
          row.expenseTitle ?? periodTitle(row.name, row.cycle, row.periodStart),
        periodStart: row.periodStart,
        dueOn: row.dueOn,
        amount: row.expenseAmount ?? row.chargeAmount,
        status: live
          ? row.outstanding > 0
            ? 'COLLECTING'
            : 'COLLECTED'
          : row.expenseId === null
            ? 'UPCOMING'
            : 'DELETED',
        outstandingCount: live ? row.outstanding : 0,
        expenseId: live ? row.expenseId : null,
      };
    });
  }

  /**
   * Creates the periods that come into range and posts the due ones, for all
   * active charges or those of one room. Safe to run again at any time.
   */
  async runPeriods(
    roomId?: string,
  ): Promise<{ posted: number; failed: number }> {
    const charges = await this.db
      .select({ id: recurringCharges.id, roomId: recurringCharges.roomId })
      .from(recurringCharges)
      .innerJoin(rooms, eq(rooms.id, recurringCharges.roomId))
      .where(
        and(
          eq(recurringCharges.status, 'ACTIVE'),
          eq(rooms.status, 'ACTIVE'),
          roomId ? eq(recurringCharges.roomId, roomId) : undefined,
        ),
      )
      .orderBy(asc(recurringCharges.roomId), asc(recurringCharges.id));
    let posted = 0;
    let failed = 0;
    for (const charge of charges) {
      const count = await this.process(charge.roomId, charge.id);
      if (count === null) failed += 1;
      else posted += count;
    }
    return { posted, failed };
  }

  /** Reminds the payer and the members sharing each upcoming period, once. */
  async remindUpcoming(roomId?: string): Promise<number> {
    const today = currentLocalDate();
    const upcoming = await this.db
      .select({ period: chargePeriods, charge: recurringCharges })
      .from(chargePeriods)
      .innerJoin(
        recurringCharges,
        eq(recurringCharges.id, chargePeriods.chargeId),
      )
      .innerJoin(rooms, eq(rooms.id, chargePeriods.roomId))
      .where(
        and(
          isNull(chargePeriods.expenseId),
          isNull(chargePeriods.remindedAt),
          gt(chargePeriods.dueOn, today),
          eq(recurringCharges.status, 'ACTIVE'),
          eq(rooms.status, 'ACTIVE'),
          roomId ? eq(chargePeriods.roomId, roomId) : undefined,
        ),
      )
      .orderBy(asc(chargePeriods.dueOn));
    let reminded = 0;
    for (const { period, charge } of upcoming) {
      // Claimed first, so two runs never remind twice.
      const claimed = await this.db
        .update(chargePeriods)
        .set({ remindedAt: new Date() })
        .where(
          and(
            eq(chargePeriods.id, period.id),
            isNull(chargePeriods.remindedAt),
          ),
        )
        .returning({ id: chargePeriods.id });
      if (!claimed.length) continue;
      reminded += 1;
      await this.remind(charge, period);
    }
    return reminded;
  }

  private async remind(charge: Charge, period: Period) {
    const members = await this.participants(this.db, charge);
    const [payer] = await this.db
      .select({ name: users.displayName })
      .from(roomMembers)
      .innerJoin(users, eq(users.id, roomMembers.userId))
      .where(eq(roomMembers.id, charge.payerMemberId));
    const notice = {
      roomId: charge.roomId,
      type: 'charge.due',
      title: `Sắp đến hạn: ${periodTitle(charge.name, charge.cycle, period.periodStart)}`,
      data: { chargeId: charge.id },
    };
    const total = `${formatVnd(charge.amount)}, hạn ${dayMonth(period.dueOn)}`;
    await this.notifications.notifyMembers([charge.payerMemberId], {
      ...notice,
      body: `Bạn trả trước ${total}`,
    });
    await this.notifications.notifyMembers(
      members
        .map((m) => m.memberId)
        .filter((memberId) => memberId !== charge.payerMemberId),
      { ...notice, body: `${payer.name} trả trước ${total}` },
    );
  }

  /** Lets a due or upcoming period show up without waiting for the job. */
  private async afterChange(roomId: string, id: string) {
    await this.process(roomId, id);
    return this.get(roomId, id);
  }

  /**
   * One charge in one transaction. A period that cannot be posted, e.g. its
   * payer left, pauses the charge and stays open until the owner resumes it.
   * Returns how many periods were posted, or null on an unexpected error.
   */
  private async process(roomId: string, id: string): Promise<number | null> {
    try {
      const result = await this.db.transaction(async (tx) => {
        const [room] = await tx
          .select({ status: rooms.status })
          .from(rooms)
          .where(eq(rooms.id, roomId))
          .for('share');
        const [charge] = await tx
          .select()
          .from(recurringCharges)
          .where(eq(recurringCharges.id, id))
          .for('update');
        if (room?.status !== 'ACTIVE' || charge?.status !== 'ACTIVE')
          return null;
        return this.advance(tx, charge);
      });
      if (!result) return 0;
      const { charge, creator, posted, stuck } = result;
      for (const expenseId of posted) {
        const expense = await this.expenses.get(creator, expenseId);
        await this.expenses.notifyCreated(null, expense);
      }
      if (stuck) await this.notifyStuck(charge, stuck);
      return posted.length;
    } catch (error) {
      this.logger.error(`Failed to process recurring charge ${id}`, error);
      return null;
    }
  }

  private async advance(tx: Transaction, charge: Charge) {
    const today = currentLocalDate();
    const missing = periodsDueBy(
      charge,
      await this.lastPeriodStart(tx, charge.id),
      addDays(today, charge.remindDaysBefore),
    );
    if (missing.length > 0) {
      await tx
        .insert(chargePeriods)
        .values(
          missing.map((period) => ({
            ...period,
            roomId: charge.roomId,
            chargeId: charge.id,
          })),
        )
        .onConflictDoNothing();
    }
    const [creator] = await tx
      .select({
        id: roomMembers.id,
        roomId: roomMembers.roomId,
        userId: roomMembers.userId,
        role: roomMembers.role,
        status: roomMembers.status,
        permissions: roomMembers.permissions,
      })
      .from(roomMembers)
      .where(eq(roomMembers.id, charge.createdByMemberId));
    const due = await tx
      .select()
      .from(chargePeriods)
      .where(
        and(
          eq(chargePeriods.chargeId, charge.id),
          isNull(chargePeriods.expenseId),
          lte(chargePeriods.dueOn, today),
        ),
      )
      .orderBy(asc(chargePeriods.dueOn))
      .for('update');

    const posted: string[] = [];
    let stuck: Period | null = null;
    for (const period of due) {
      try {
        // A savepoint: a refused period must not undo the ones before it.
        posted.push(
          await tx.transaction((nested) =>
            this.post(nested, creator, charge, period),
          ),
        );
      } catch (error) {
        if (!(error instanceof HttpException)) throw error;
        this.logger.warn(
          `Pausing recurring charge ${charge.id}: ${error.message}`,
        );
        stuck = period;
        break;
      }
    }
    const status = stuck
      ? 'PAUSED'
      : charge.endsOn && charge.endsOn < today
        ? 'ENDED'
        : null;
    if (status) {
      await tx
        .update(recurringCharges)
        .set({ status })
        .where(eq(recurringCharges.id, charge.id));
    }
    return { charge, creator, posted, stuck };
  }

  private async post(
    tx: Transaction,
    creator: RoomMembership,
    charge: Charge,
    period: Period,
  ): Promise<string> {
    const stay = periodRange(charge.cycle, period.periodStart);
    const expenseId = await this.expenses.createInTransaction(
      tx,
      creator,
      {
        title: periodTitle(charge.name, charge.cycle, period.periodStart),
        amount: charge.amount,
        category: charge.category,
        spentOn: period.dueOn,
        payerMemberId: charge.payerMemberId,
        splitMode: charge.splitMode,
        members: await this.participants(tx, charge),
        ...(charge.splitMode === 'DAYS' && {
          stayFrom: stay.from,
          stayTo: stay.to,
        }),
      },
      { source: 'RECURRING', sourceId: period.id },
    );
    await tx
      .update(chargePeriods)
      .set({ expenseId })
      .where(eq(chargePeriods.id, period.id));
    return expenseId;
  }

  private async notifyStuck(charge: Charge, period: Period) {
    const [room] = await this.db
      .select({ ownerMemberId: rooms.ownerMemberId })
      .from(rooms)
      .where(eq(rooms.id, charge.roomId));
    if (!room?.ownerMemberId) return;
    await this.notifications.notifyMembers([room.ownerMemberId], {
      roomId: charge.roomId,
      type: 'charge.paused',
      title: `Đã tạm dừng: ${charge.name}`,
      body: `Chưa ghi được kỳ ${dayMonth(period.dueOn)}. Kiểm tra người trả và cách chia rồi bật lại.`,
      data: { chargeId: charge.id },
    });
  }

  /** Who shares a period posted now; `allMembers` follows the room. */
  private async participants(
    db: Db,
    charge: Pick<Charge, 'id' | 'roomId' | 'allMembers'>,
  ): Promise<SplitMemberDto[]> {
    if (!charge.allMembers) return this.shares(db, charge.id);
    return db
      .select({ memberId: roomMembers.id })
      .from(roomMembers)
      .where(
        and(
          eq(roomMembers.roomId, charge.roomId),
          eq(roomMembers.status, 'ACTIVE'),
        ),
      )
      .orderBy(asc(roomMembers.id));
  }

  private async shares(db: Db, chargeId: string): Promise<SplitMemberDto[]> {
    const rows = await db
      .select({
        memberId: recurringChargeShares.memberId,
        weight: recurringChargeShares.weight,
      })
      .from(recurringChargeShares)
      .where(eq(recurringChargeShares.chargeId, chargeId))
      .orderBy(asc(recurringChargeShares.memberId));
    return rows.map(({ memberId, weight }) => ({
      memberId,
      weight: weight === null ? undefined : Number(weight),
    }));
  }

  private async lastPeriodStart(db: Db, chargeId: string) {
    const [row] = await db
      .select({ last: max(chargePeriods.periodStart) })
      .from(chargePeriods)
      .where(eq(chargePeriods.chargeId, chargeId));
    return row.last;
  }

  /** Periods already due stay: they still have to be posted. */
  private async dropUpcoming(tx: Transaction, chargeId: string, today: string) {
    await tx
      .delete(chargePeriods)
      .where(
        and(
          eq(chargePeriods.chargeId, chargeId),
          isNull(chargePeriods.expenseId),
          gt(chargePeriods.dueOn, today),
        ),
      );
  }

  /**
   * Replaces the periods that are not due yet and returns the new
   * `resumedOn`, so a new due day never bills past months. When the next
   * period would now be overdue, it is due today instead of being lost.
   */
  private async reschedule(
    tx: Transaction,
    current: Charge,
    next: Charge,
    today: string,
  ): Promise<string> {
    if (next.cycle !== current.cycle) {
      const created = await tx.$count(
        chargePeriods,
        and(
          eq(chargePeriods.chargeId, current.id),
          lte(chargePeriods.dueOn, today),
        ),
      );
      if (created > 0) {
        throw new ConflictException(
          'The cycle cannot change after the first period; end this charge and create another',
        );
      }
    }
    await this.dropUpcoming(tx, current.id, today);
    if (
      next.status === 'ACTIVE' &&
      next.cycle === current.cycle &&
      next.dueDay !== current.dueDay &&
      next.startsOn <= today
    ) {
      const pending = nextPeriod(
        current,
        await this.lastPeriodStart(tx, current.id),
      );
      if (pending && periodAt(next, pending.periodStart).dueOn < today) {
        await tx.insert(chargePeriods).values({
          roomId: current.roomId,
          chargeId: current.id,
          periodStart: pending.periodStart,
          dueOn: today,
        });
      }
    }
    return today;
  }

  /**
   * A split that can be posted: an active payer, active members and weights
   * that add up. Returns it with lowercase IDs.
   */
  private async checkSplit(
    tx: Transaction,
    roomId: string,
    input: SplitSettings,
  ): Promise<SplitSettings> {
    const { amount, splitMode, allMembers } = input;
    const weighted = splitMode === 'PERCENT' || splitMode === 'FIXED';
    const payerMemberId = input.payerMemberId.toLowerCase();
    const members = input.members.map(({ memberId, weight }) => ({
      memberId: memberId.toLowerCase(),
      weight: weighted ? weight : undefined,
    }));
    if (allMembers) {
      if (weighted)
        throw unprocessable(
          'allMembers',
          'allMembers can only be used with EQUAL and DAYS',
        );
      if (members.length > 0)
        throw unprocessable('members', 'Send members or allMembers, not both');
    } else {
      members.forEach(({ weight }, index) => {
        if (weight !== undefined && weight <= 0)
          throw unprocessable(
            `members.${index}.weight`,
            'weight must be above 0; leave out a member who pays nothing',
          );
      });
      // The days are only known when a period is posted.
      this.splitter.split(
        amount,
        splitMode === 'DAYS' ? 'EQUAL' : splitMode,
        members,
      );
    }

    const ids = [payerMemberId, ...members.map((m) => m.memberId)];
    const rows = await tx
      .select({ id: roomMembers.id })
      .from(roomMembers)
      .where(
        and(
          eq(roomMembers.roomId, roomId),
          eq(roomMembers.status, 'ACTIVE'),
          inArray(roomMembers.id, ids),
        ),
      );
    const active = new Set(rows.map((row) => row.id));
    if (!active.has(payerMemberId))
      throw unprocessable(
        'payerMemberId',
        'payerMemberId is not an active member of this room',
      );
    const outsider = members.findIndex((m) => !active.has(m.memberId));
    if (outsider >= 0)
      throw unprocessable(
        `members.${outsider}.memberId`,
        'memberId is not an active member of this room',
      );
    return { amount, splitMode, allMembers, payerMemberId, members };
  }

  private async saveShares(
    tx: Transaction,
    roomId: string,
    chargeId: string,
    members: SplitMemberDto[],
  ) {
    await tx
      .delete(recurringChargeShares)
      .where(eq(recurringChargeShares.chargeId, chargeId));
    if (members.length === 0) return;
    await tx.insert(recurringChargeShares).values(
      members.map(({ memberId, weight }) => ({
        roomId,
        chargeId,
        memberId,
        weight: weight === undefined ? null : String(weight),
      })),
    );
  }

  /** Room first, then charge: the same order as the job and member removal. */
  private async lockRoom(tx: Transaction, member: RoomMembership) {
    const [room] = await tx
      .select({ status: rooms.status, ownerMemberId: rooms.ownerMemberId })
      .from(rooms)
      .where(eq(rooms.id, member.roomId))
      .for('share');
    if (room?.status !== 'ACTIVE' || room.ownerMemberId !== member.id)
      throw new ForbiddenException();
  }

  private async lockCharge(
    tx: Transaction,
    member: RoomMembership,
    id: string,
  ): Promise<Charge> {
    await this.lockRoom(tx, member);
    const [charge] = await tx
      .select()
      .from(recurringCharges)
      .where(
        and(
          eq(recurringCharges.id, id),
          eq(recurringCharges.roomId, member.roomId),
        ),
      )
      .for('update');
    if (!charge) throw new NotFoundException('Recurring charge not found');
    if (charge.status === 'ENDED')
      throw new ConflictException('This recurring charge has ended');
    return charge;
  }

  private async get(roomId: string, id: string): Promise<RecurringChargeDto> {
    const [charge] = await this.load(roomId, id);
    if (!charge) throw new NotFoundException('Recurring charge not found');
    return charge;
  }

  /** Active charges first, then paused and ended ones, each by name. */
  private async load(
    roomId: string,
    id?: string,
  ): Promise<RecurringChargeDto[]> {
    const rows = await this.db
      .select({
        charge: recurringCharges,
        payerName: users.displayName,
        payerAvatarUrl: users.avatarUrl,
        payerAvatarFileId: users.avatarFileId,
      })
      .from(recurringCharges)
      .innerJoin(
        roomMembers,
        eq(roomMembers.id, recurringCharges.payerMemberId),
      )
      .innerJoin(users, eq(users.id, roomMembers.userId))
      .where(
        and(
          eq(recurringCharges.roomId, roomId),
          id ? eq(recurringCharges.id, id) : undefined,
        ),
      )
      .orderBy(
        asc(recurringCharges.status),
        asc(recurringCharges.name),
        asc(recurringCharges.id),
      );
    if (rows.length === 0) return [];
    const ids = rows.map((row) => row.charge.id);

    const shares = await this.db
      .select({
        chargeId: recurringChargeShares.chargeId,
        memberId: recurringChargeShares.memberId,
        weight: recurringChargeShares.weight,
        displayName: users.displayName,
        avatarUrl: users.avatarUrl,
        avatarFileId: users.avatarFileId,
      })
      .from(recurringChargeShares)
      .innerJoin(
        roomMembers,
        eq(roomMembers.id, recurringChargeShares.memberId),
      )
      .innerJoin(users, eq(users.id, roomMembers.userId))
      .where(inArray(recurringChargeShares.chargeId, ids))
      .orderBy(asc(users.displayName), asc(recurringChargeShares.memberId));
    const members = new Map<string, ChargeMemberDto[]>();
    for (const share of shares) {
      const list = members.get(share.chargeId) ?? [];
      list.push({
        memberId: share.memberId,
        displayName: share.displayName,
        avatarUrl: this.fileUrls.resolveAvatarUrl(
          share.avatarFileId,
          share.avatarUrl,
        ),
        weight: share.weight === null ? null : Number(share.weight),
      });
      members.set(share.chargeId, list);
    }

    const created = await this.db
      .select({
        chargeId: chargePeriods.chargeId,
        last: max(chargePeriods.periodStart),
        nextDueOn: min(
          sql`case when ${chargePeriods.expenseId} is null then ${chargePeriods.dueOn} end`,
        ).mapWith(chargePeriods.dueOn),
      })
      .from(chargePeriods)
      .where(inArray(chargePeriods.chargeId, ids))
      .groupBy(chargePeriods.chargeId);
    const periods = new Map(created.map((row) => [row.chargeId, row]));

    return rows.map(({ charge, ...payer }) => {
      const period = periods.get(charge.id);
      return {
        id: charge.id,
        name: charge.name,
        amount: charge.amount,
        category: charge.category,
        cycle: charge.cycle,
        dueDay: charge.dueDay,
        remindDaysBefore: charge.remindDaysBefore,
        splitMode: charge.splitMode,
        allMembers: charge.allMembers,
        members: members.get(charge.id) ?? [],
        payer: {
          memberId: charge.payerMemberId,
          displayName: payer.payerName,
          avatarUrl: this.fileUrls.resolveAvatarUrl(
            payer.payerAvatarFileId,
            payer.payerAvatarUrl,
          ),
        },
        startsOn: charge.startsOn,
        endsOn: charge.endsOn,
        status: charge.status,
        nextDueOn:
          charge.status === 'ACTIVE'
            ? (period?.nextDueOn ??
              nextPeriod(charge, period?.last ?? null)?.dueOn ??
              null)
            : null,
      };
    });
  }
}
