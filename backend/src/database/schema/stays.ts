import { sql } from 'drizzle-orm';
import {
  boolean,
  check,
  date,
  foreignKey,
  index,
  snakeCase,
  text,
  unique,
  uniqueIndex,
  uuid,
} from 'drizzle-orm/pg-core';
import { id, money, timestamptz } from '../columns.js';
import { is, isIn, nonBlank, resolvedWhenNotPending } from '../helpers.js';
import {
  absenceReason,
  leaveStatus,
  ownershipReason,
  requestStatus,
} from './enums.js';
import { roomMembers, rooms } from './rooms.js';

/**
 * README §6.1 (F5, F6). Owner: Nghĩa. The no-overlap exclusion constraint
 * and the calendar GiST index on absences are in the custom constraints
 * migration (they need `btree_gist`).
 */

export const absences = snakeCase.table(
  'absences',
  {
    id: id(),
    roomId: uuid()
      .notNull()
      .references(() => rooms.id),
    memberId: uuid().notNull(),
    startDate: date().notNull(),
    endDate: date().notNull(),
    reason: absenceReason().notNull(),
    note: text(),
    status: requestStatus().notNull().default('PENDING'),
    requestedAt: timestamptz().notNull().defaultNow(),
    reviewedByMemberId: uuid(),
    resolvedAt: timestamptz(),
    rejectReason: text(),
  },
  (t) => [
    foreignKey({
      name: 'absences_member_fk',
      columns: [t.roomId, t.memberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'absences_reviewer_fk',
      columns: [t.roomId, t.reviewedByMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    index('absences_review_idx').on(t.roomId, t.status, t.requestedAt.desc()),
    check('absences_dates', sql`${t.endDate} >= ${t.startDate}`),
    check(
      'absences_other_note',
      sql`${t.reason} <> 'OTHER' or ${nonBlank(t.note)}`,
    ),
    check(
      'absences_resolution',
      resolvedWhenNotPending(t.status, t.resolvedAt),
    ),
    check(
      'absences_reviewer',
      sql`not ${isIn(t.status, ['APPROVED', 'REJECTED'])} or ${t.reviewedByMemberId} is not null`,
    ),
    check(
      'absences_reject_reason',
      sql`${t.status} <> 'REJECTED' or ${nonBlank(t.rejectReason)}`,
    ),
  ],
);

export const leaveRequests = snakeCase.table(
  'leave_requests',
  {
    id: id(),
    roomId: uuid()
      .notNull()
      .references(() => rooms.id),
    memberId: uuid().notNull(),
    successorMemberId: uuid(),
    note: text(),
    status: leaveStatus().notNull().default('PENDING'),
    fundRefund: money().notNull().default(0),
    // The member's answer to "did you get your deposit back?" (F26). Null when
    // they had no paid deposit or did not answer. It never blocks the request.
    depositReturned: boolean(),
    requestedAt: timestamptz().notNull().defaultNow(),
    reviewedByMemberId: uuid(),
    resolvedAt: timestamptz(),
    rejectReason: text(),
  },
  (t) => [
    unique('leave_requests_room_id_id_key').on(t.roomId, t.id),
    foreignKey({
      name: 'leave_requests_member_fk',
      columns: [t.roomId, t.memberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'leave_requests_successor_fk',
      columns: [t.roomId, t.successorMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'leave_requests_reviewer_fk',
      columns: [t.roomId, t.reviewedByMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    uniqueIndex('leave_requests_one_pending')
      .on(t.memberId)
      .where(is(t.status, 'PENDING')),
    index('leave_requests_room_idx').on(
      t.roomId,
      t.status,
      t.requestedAt.desc(),
    ),
    check('leave_requests_refund', sql`${t.fundRefund} >= 0`),
    check(
      'leave_requests_successor_differs',
      sql`${t.successorMemberId} is null or ${t.successorMemberId} <> ${t.memberId}`,
    ),
    check(
      'leave_requests_resolution',
      resolvedWhenNotPending(t.status, t.resolvedAt),
    ),
    check(
      'leave_requests_reviewer',
      sql`not ${isIn(t.status, ['APPROVED', 'REJECTED'])} or ${t.reviewedByMemberId} is not null`,
    ),
    check(
      'leave_requests_reject_reason',
      sql`${t.status} <> 'REJECTED' or ${nonBlank(t.rejectReason)}`,
    ),
  ],
);

export const ownershipTransfers = snakeCase.table(
  'ownership_transfers',
  {
    id: id(),
    roomId: uuid()
      .notNull()
      .references(() => rooms.id),
    fromMemberId: uuid().notNull(),
    toMemberId: uuid().notNull(),
    reason: ownershipReason().notNull(),
    leaveRequestId: uuid().unique(),
    initiatedByMemberId: uuid(),
    createdAt: timestamptz().notNull().defaultNow(),
  },
  (t) => [
    foreignKey({
      name: 'ownership_transfers_from_fk',
      columns: [t.roomId, t.fromMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'ownership_transfers_to_fk',
      columns: [t.roomId, t.toMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'ownership_transfers_initiator_fk',
      columns: [t.roomId, t.initiatedByMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'ownership_transfers_leave_fk',
      columns: [t.roomId, t.leaveRequestId],
      foreignColumns: [leaveRequests.roomId, leaveRequests.id],
    }),
    index('ownership_transfers_room_idx').on(t.roomId, t.createdAt.desc()),
    check(
      'ownership_transfers_members_differ',
      sql`${t.fromMemberId} <> ${t.toMemberId}`,
    ),
    check(
      'ownership_transfers_leave_link',
      sql`(${is(t.reason, 'LEAVE')}) = (${t.leaveRequestId} is not null)`,
    ),
    check(
      'ownership_transfers_initiator',
      sql`(${is(t.reason, 'MANUAL')}) = (${t.initiatedByMemberId} is not null) or ${is(t.reason, 'LEAVE')}`,
    ),
  ],
);
