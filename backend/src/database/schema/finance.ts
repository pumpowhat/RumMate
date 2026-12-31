import { sql } from 'drizzle-orm';
import {
  boolean,
  check,
  date,
  foreignKey,
  index,
  integer,
  jsonb,
  numeric,
  primaryKey,
  snakeCase,
  text,
  unique,
  uniqueIndex,
  uuid,
} from 'drizzle-orm/pg-core';
import { id, money, timestamps, timestamptz } from '../columns.js';
import {
  is,
  isIn,
  nonBlank,
  resolvedWhenNotPending,
  setTogether,
} from '../helpers.js';
import {
  chargeCycle,
  chargeStatus,
  depositStatus,
  expenseCategory,
  expenseSource,
  fundTxnKind,
  paymentRejectReason,
  paymentStatus,
  settlementKind,
  splitMode,
} from './enums.js';
import { files } from './files.js';
import { roomMembers, rooms } from './rooms.js';
import { leaveRequests } from './stays.js';

/**
 * README §6.2 (F12, F14, F16–F18, F26). Owner: Nghĩa.
 *
 * Rules that need more than one row are constraint triggers in the custom
 * constraints migration: an expense's splits add up to its amount, with
 * weights that match its split mode. FKs to expenses and files that use
 * `ON DELETE SET NULL (column)` are there too.
 */

export const expenses = snakeCase.table(
  'expenses',
  {
    id: id(),
    roomId: uuid()
      .notNull()
      .references(() => rooms.id),
    payerMemberId: uuid().notNull(),
    createdByMemberId: uuid().notNull(),
    title: text().notNull(),
    amount: money().notNull(),
    category: expenseCategory().notNull().default('OTHER'),
    spentOn: date().notNull(),
    splitMode: splitMode().notNull(),
    stayFrom: date(),
    stayTo: date(),
    source: expenseSource().notNull().default('MANUAL'),
    sourceId: uuid(),
    receiptFileId: uuid(),
    note: text(),
    ...timestamps,
    deletedAt: timestamptz(),
  },
  (t) => [
    unique('expenses_room_id_id_key').on(t.roomId, t.id),
    foreignKey({
      name: 'expenses_payer_fk',
      columns: [t.roomId, t.payerMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'expenses_creator_fk',
      columns: [t.roomId, t.createdByMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    // A deleted expense frees its source, so a utility reading can be billed again.
    uniqueIndex('expenses_source_once')
      .on(t.source, t.sourceId)
      .where(sql`${t.source} <> 'MANUAL' and ${t.deletedAt} is null`),
    index('expenses_ledger_idx')
      .on(t.roomId, t.spentOn.desc(), t.createdAt.desc(), t.id.desc())
      .where(sql`${t.deletedAt} is null`),
    index('expenses_category_idx')
      .on(t.roomId, t.category, t.spentOn)
      .where(sql`${t.deletedAt} is null`),
    index('expenses_payer_idx')
      .on(t.roomId, t.payerMemberId, t.spentOn.desc())
      .where(sql`${t.deletedAt} is null`),
    check('expenses_title_nonblank', nonBlank(t.title)),
    check('expenses_amount_positive', sql`${t.amount} > 0`),
    check(
      'expenses_stay_period',
      sql`(${is(t.splitMode, 'DAYS')} and ${t.stayFrom} is not null and ${t.stayTo} >= ${t.stayFrom})
        or (${t.splitMode} <> 'DAYS' and ${t.stayFrom} is null and ${t.stayTo} is null)`,
    ),
    check(
      'expenses_source_id',
      sql`(${is(t.source, 'MANUAL')}) = (${t.sourceId} is null)`,
    ),
  ],
);

export const expenseSplits = snakeCase.table(
  'expense_splits',
  {
    expenseId: uuid().notNull(),
    memberId: uuid().notNull(),
    roomId: uuid().notNull(),
    share: money().notNull(),
    // Percent for PERCENT, whole days for DAYS, null otherwise (trigger).
    weight: numeric({ precision: 7, scale: 2 }),
  },
  (t) => [
    primaryKey({ columns: [t.expenseId, t.memberId] }),
    foreignKey({
      name: 'expense_splits_expense_fk',
      columns: [t.roomId, t.expenseId],
      foreignColumns: [expenses.roomId, expenses.id],
    }).onDelete('cascade'),
    foreignKey({
      name: 'expense_splits_member_fk',
      columns: [t.roomId, t.memberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    index('expense_splits_member_idx').on(t.roomId, t.memberId, t.expenseId),
    check('expense_splits_share', sql`${t.share} >= 0`),
    check(
      'expense_splits_weight',
      sql`${t.weight} is null or ${t.weight} >= 0`,
    ),
  ],
);

export const recurringCharges = snakeCase.table(
  'recurring_charges',
  {
    id: id(),
    roomId: uuid()
      .notNull()
      .references(() => rooms.id),
    payerMemberId: uuid().notNull(),
    createdByMemberId: uuid().notNull(),
    name: text().notNull(),
    amount: money().notNull(),
    category: expenseCategory().notNull().default('RENT'),
    cycle: chargeCycle().notNull().default('MONTHLY'),
    dueDay: integer().notNull(),
    remindDaysBefore: integer().notNull().default(3),
    splitMode: splitMode().notNull().default('EQUAL'),
    allMembers: boolean().notNull().default(true),
    startsOn: date().notNull(),
    endsOn: date(),
    // Set on resume or a new due day: periods due earlier are never created.
    resumedOn: date(),
    status: chargeStatus().notNull().default('ACTIVE'),
    ...timestamps,
  },
  (t) => [
    unique('recurring_charges_room_id_id_key').on(t.roomId, t.id),
    foreignKey({
      name: 'recurring_charges_payer_fk',
      columns: [t.roomId, t.payerMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'recurring_charges_creator_fk',
      columns: [t.roomId, t.createdByMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    index('recurring_charges_active_idx')
      .on(t.roomId)
      .where(is(t.status, 'ACTIVE')),
    check('recurring_charges_name_nonblank', nonBlank(t.name)),
    check('recurring_charges_amount_positive', sql`${t.amount} > 0`),
    check(
      'recurring_charges_remind_days',
      sql`${t.remindDaysBefore} between 0 and 14`,
    ),
    check(
      'recurring_charges_due_day',
      sql`(${is(t.cycle, 'MONTHLY')} and ${t.dueDay} between 1 and 31)
        or (${is(t.cycle, 'WEEKLY')} and ${t.dueDay} between 1 and 7)`,
    ),
    check(
      'recurring_charges_end',
      sql`${t.endsOn} is null or ${t.endsOn} >= ${t.startsOn}`,
    ),
    check(
      'recurring_charges_all_members_mode',
      sql`not ${t.allMembers} or ${isIn(t.splitMode, ['EQUAL', 'DAYS'])}`,
    ),
  ],
);

export const recurringChargeShares = snakeCase.table(
  'recurring_charge_shares',
  {
    chargeId: uuid().notNull(),
    memberId: uuid().notNull(),
    roomId: uuid().notNull(),
    // Percent for PERCENT, VND for FIXED, null for EQUAL and DAYS.
    weight: numeric({ precision: 15, scale: 2 }),
  },
  (t) => [
    primaryKey({ columns: [t.chargeId, t.memberId] }),
    foreignKey({
      name: 'recurring_charge_shares_charge_fk',
      columns: [t.roomId, t.chargeId],
      foreignColumns: [recurringCharges.roomId, recurringCharges.id],
    }).onDelete('cascade'),
    foreignKey({
      name: 'recurring_charge_shares_member_fk',
      columns: [t.roomId, t.memberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    check(
      'recurring_charge_shares_weight',
      sql`${t.weight} is null or ${t.weight} > 0`,
    ),
  ],
);

export const chargePeriods = snakeCase.table(
  'charge_periods',
  {
    id: id(),
    roomId: uuid().notNull(),
    chargeId: uuid().notNull(),
    periodStart: date().notNull(),
    dueOn: date().notNull(),
    remindedAt: timestamptz(),
    expenseId: uuid().unique(),
    createdAt: timestamptz().notNull().defaultNow(),
  },
  (t) => [
    foreignKey({
      name: 'charge_periods_charge_fk',
      columns: [t.roomId, t.chargeId],
      foreignColumns: [recurringCharges.roomId, recurringCharges.id],
    }),
    unique('charge_periods_charge_period_key').on(t.chargeId, t.periodStart),
    index('charge_periods_unposted_idx')
      .on(t.dueOn)
      .where(sql`${t.expenseId} is null`),
    check('charge_periods_due', sql`${t.dueOn} >= ${t.periodStart}`),
  ],
);

export const payments = snakeCase.table(
  'payments',
  {
    id: id(),
    roomId: uuid()
      .notNull()
      .references(() => rooms.id),
    fromMemberId: uuid().notNull(),
    toMemberId: uuid().notNull(),
    amount: money().notNull(),
    expenseId: uuid(),
    proofFileId: uuid().notNull(),
    note: text(),
    status: paymentStatus().notNull().default('PENDING'),
    rejectReason: paymentRejectReason(),
    rejectNote: text(),
    resendOfPaymentId: uuid().unique(),
    createdAt: timestamptz().notNull().defaultNow(),
    resolvedAt: timestamptz(),
  },
  (t) => [
    unique('payments_room_id_id_key').on(t.roomId, t.id),
    foreignKey({
      name: 'payments_from_fk',
      columns: [t.roomId, t.fromMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'payments_to_fk',
      columns: [t.roomId, t.toMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'payments_expense_fk',
      columns: [t.roomId, t.expenseId],
      foreignColumns: [expenses.roomId, expenses.id],
    }),
    foreignKey({
      name: 'payments_proof_fk',
      columns: [t.roomId, t.proofFileId],
      foreignColumns: [files.roomId, files.id],
    }),
    foreignKey({
      name: 'payments_resend_fk',
      columns: [t.roomId, t.resendOfPaymentId],
      foreignColumns: [t.roomId, t.id],
    }),
    index('payments_inbox_idx').on(
      t.roomId,
      t.toMemberId,
      t.status,
      t.createdAt.desc(),
    ),
    index('payments_sent_idx').on(t.roomId, t.fromMemberId, t.createdAt.desc()),
    index('payments_history_idx').on(t.roomId, t.createdAt.desc(), t.id.desc()),
    index('payments_expense_idx').on(t.expenseId, t.status),
    check('payments_members_differ', sql`${t.fromMemberId} <> ${t.toMemberId}`),
    check('payments_amount_positive', sql`${t.amount} > 0`),
    check(
      'payments_resolution',
      resolvedWhenNotPending(t.status, t.resolvedAt),
    ),
    check(
      'payments_reject_reason',
      sql`(${is(t.status, 'REJECTED')}) = (${t.rejectReason} is not null)`,
    ),
    check(
      'payments_reject_note',
      sql`${t.rejectReason} is distinct from 'OTHER' or ${nonBlank(t.rejectNote)}`,
    ),
  ],
);

export const memberBalances = snakeCase.table(
  'member_balances',
  {
    memberId: uuid().primaryKey(),
    roomId: uuid().notNull(),
    net: money().notNull().default(0),
    updatedAt: timestamptz().notNull().defaultNow(),
  },
  (t) => [
    foreignKey({
      name: 'member_balances_member_fk',
      columns: [t.roomId, t.memberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    index('member_balances_room_idx').on(t.roomId),
  ],
);

export const roomFunds = snakeCase.table(
  'room_funds',
  {
    roomId: uuid()
      .primaryKey()
      .references(() => rooms.id),
    balance: money().notNull().default(0),
    monthlyContribution: money().notNull().default(0),
    updatedAt: timestamptz().notNull().defaultNow(),
  },
  (t) => [
    check('room_funds_balance', sql`${t.balance} >= 0`),
    check('room_funds_contribution', sql`${t.monthlyContribution} >= 0`),
  ],
);

export const fundTxns = snakeCase.table(
  'fund_txns',
  {
    id: id(),
    roomId: uuid()
      .notNull()
      .references(() => roomFunds.roomId),
    memberId: uuid().notNull(),
    recordedByMemberId: uuid().notNull(),
    kind: fundTxnKind().notNull(),
    amount: money().notNull(),
    periodMonth: date(),
    reason: text(),
    fileId: uuid(),
    leaveRequestId: uuid().unique(),
    status: paymentStatus().notNull().default('PENDING'),
    reviewedByMemberId: uuid(),
    createdAt: timestamptz().notNull().defaultNow(),
    resolvedAt: timestamptz(),
  },
  (t) => [
    foreignKey({
      name: 'fund_txns_member_fk',
      columns: [t.roomId, t.memberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'fund_txns_recorder_fk',
      columns: [t.roomId, t.recordedByMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'fund_txns_reviewer_fk',
      columns: [t.roomId, t.reviewedByMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'fund_txns_file_fk',
      columns: [t.roomId, t.fileId],
      foreignColumns: [files.roomId, files.id],
    }),
    foreignKey({
      name: 'fund_txns_leave_fk',
      columns: [t.roomId, t.leaveRequestId],
      foreignColumns: [leaveRequests.roomId, leaveRequests.id],
    }),
    index('fund_txns_history_idx').on(
      t.roomId,
      t.createdAt.desc(),
      t.id.desc(),
    ),
    index('fund_txns_month_idx').on(t.roomId, t.periodMonth, t.memberId),
    index('fund_txns_pending_idx').on(t.roomId).where(is(t.status, 'PENDING')),
    check('fund_txns_amount_positive', sql`${t.amount} > 0`),
    check(
      'fund_txns_period_month',
      sql`(${is(t.kind, 'CONTRIBUTE')}) = (${t.periodMonth} is not null)
        and (${t.periodMonth} is null or extract(day from ${t.periodMonth}) = 1)`,
    ),
    check(
      'fund_txns_spend_proof',
      sql`${t.kind} <> 'SPEND' or (${nonBlank(t.reason)} and ${t.fileId} is not null)`,
    ),
    check(
      'fund_txns_refund_link',
      sql`(${is(t.kind, 'REFUND')}) = (${t.leaveRequestId} is not null)`,
    ),
    check(
      'fund_txns_resolution',
      sql`${resolvedWhenNotPending(t.status, t.resolvedAt)}
        and ${setTogether(t.resolvedAt, t.reviewedByMemberId)}`,
    ),
  ],
);

export const settlements = snakeCase.table(
  'settlements',
  {
    id: id(),
    roomId: uuid()
      .notNull()
      .references(() => rooms.id),
    kind: settlementKind().notNull(),
    periodStart: date(),
    periodEnd: date(),
    leaveRequestId: uuid().unique(),
    // [{ memberId, net }] summing to 0, and [{ fromMemberId, toMemberId, amount }].
    balances: jsonb().notNull(),
    transfers: jsonb().notNull(),
    createdByMemberId: uuid(),
    createdAt: timestamptz().notNull().defaultNow(),
  },
  (t) => [
    foreignKey({
      name: 'settlements_leave_fk',
      columns: [t.roomId, t.leaveRequestId],
      foreignColumns: [leaveRequests.roomId, leaveRequests.id],
    }),
    foreignKey({
      name: 'settlements_creator_fk',
      columns: [t.roomId, t.createdByMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    uniqueIndex('settlements_one_per_period')
      .on(t.roomId, t.periodStart)
      .where(is(t.kind, 'PERIOD')),
    index('settlements_room_idx').on(t.roomId, t.createdAt.desc()),
    check(
      'settlements_kind_fields',
      sql`(${is(t.kind, 'PERIOD')} and ${t.periodStart} is not null and ${t.periodEnd} >= ${t.periodStart} and ${t.leaveRequestId} is null)
        or (${is(t.kind, 'LEAVE')} and ${t.leaveRequestId} is not null)`,
    ),
    check(
      'settlements_json_arrays',
      sql`jsonb_typeof(${t.balances}) = 'array' and jsonb_typeof(${t.transfers}) = 'array'`,
    ),
  ],
);

/**
 * F26: what each member put down for the room, one row per membership. The
 * landlord holds the money, so it never touches `expenses` or
 * `member_balances`. No row means nothing is asked from the member.
 */
export const roomDeposits = snakeCase.table(
  'room_deposits',
  {
    memberId: uuid().primaryKey(),
    roomId: uuid()
      .notNull()
      .references(() => rooms.id),
    amount: money().notNull(),
    status: depositStatus().notNull().default('UNPAID'),
    // Kept once paid. A paid deposit without proof was recorded by the owner.
    proofFileId: uuid(),
    submittedAt: timestamptz(),
    // Why the owner refused the last proof, until the member sends another.
    rejectReason: text(),
    confirmedByMemberId: uuid(),
    paidAt: timestamptz(),
    ...timestamps,
  },
  (t) => [
    foreignKey({
      name: 'room_deposits_member_fk',
      columns: [t.roomId, t.memberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'room_deposits_proof_fk',
      columns: [t.roomId, t.proofFileId],
      foreignColumns: [files.roomId, files.id],
    }),
    foreignKey({
      name: 'room_deposits_confirmer_fk',
      columns: [t.roomId, t.confirmedByMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    index('room_deposits_room_idx').on(t.roomId, t.status),
    check('room_deposits_amount_positive', sql`${t.amount} > 0`),
    check(
      'room_deposits_pending_proof',
      sql`${t.status} <> 'PENDING' or (${t.proofFileId} is not null and ${t.submittedAt} is not null)`,
    ),
    check(
      'room_deposits_paid',
      sql`(${is(t.status, 'PAID')}) = (${t.paidAt} is not null) and (${t.paidAt} is null) = (${t.confirmedByMemberId} is null)`,
    ),
    check(
      'room_deposits_reject_reason',
      sql`${t.rejectReason} is null or (${is(t.status, 'UNPAID')} and ${nonBlank(t.rejectReason)})`,
    ),
  ],
);
