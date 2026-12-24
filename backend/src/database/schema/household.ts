import { sql } from 'drizzle-orm';
import {
  boolean,
  check,
  date,
  foreignKey,
  index,
  integer,
  numeric,
  primaryKey,
  snakeCase,
  text,
  time,
  unique,
  uniqueIndex,
  uuid,
} from 'drizzle-orm/pg-core';
import { id, money, timestamptz } from '../columns.js';
import {
  is,
  isIn,
  nonBlank,
  resolvedWhenNotPending,
  setTogether,
} from '../helpers.js';
import {
  choreCadence,
  chorePriority,
  choreStatus,
  requestStatus,
  shoppingOrigin,
  shoppingStatus,
} from './enums.js';
import { files } from './files.js';
import { inventoryItems } from './inventory.js';
import { roomMembers, rooms } from './rooms.js';

/**
 * README §6.3 chores, rotation, swaps and shopping (F20–F23). Owner: Khang.
 * `stock_movements` (Nhật, F24) is here because it references
 * `shopping_items`. The deferrable unique queue position and the shopping
 * expense FK (SET NULL) are in the custom constraints migration.
 */

export const choreRotations = snakeCase.table(
  'chore_rotations',
  {
    id: id(),
    roomId: uuid()
      .notNull()
      .references(() => rooms.id),
    createdByMemberId: uuid().notNull(),
    title: text().notNull(),
    description: text(),
    priority: chorePriority().notNull().default('NORMAL'),
    // A turn every `interval` days, weeks or months, counted from `startDate`.
    cadence: choreCadence().notNull().default('WEEKLY'),
    interval: integer().notNull().default(1),
    startDate: date().notNull(),
    // Wall-clock time in Asia/Ho_Chi_Minh.
    dueTime: time().notNull(),
    enabled: boolean().notNull().default(true),
    // Turns before this date do not count toward the current member order.
    queueSince: date().notNull(),
    deletedAt: timestamptz(),
  },
  (t) => [
    unique('chore_rotations_room_id_id_key').on(t.roomId, t.id),
    foreignKey({
      name: 'chore_rotations_creator_fk',
      columns: [t.roomId, t.createdByMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    index('chore_rotations_enabled_idx')
      .on(t.roomId, t.id)
      .where(sql`${t.enabled} and ${t.deletedAt} is null`),
    check('chore_rotations_title_nonblank', nonBlank(t.title)),
    check('chore_rotations_interval', sql`${t.interval} between 1 and 30`),
  ],
);

export const choreRotationMembers = snakeCase.table(
  'chore_rotation_members',
  {
    rotationId: uuid().notNull(),
    memberId: uuid().notNull(),
    roomId: uuid().notNull(),
    position: integer().notNull(),
  },
  (t) => [
    primaryKey({ columns: [t.rotationId, t.memberId] }),
    foreignKey({
      name: 'chore_rotation_members_rotation_fk',
      columns: [t.roomId, t.rotationId],
      foreignColumns: [choreRotations.roomId, choreRotations.id],
    }).onDelete('cascade'),
    foreignKey({
      name: 'chore_rotation_members_member_fk',
      columns: [t.roomId, t.memberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    check('chore_rotation_members_position', sql`${t.position} > 0`),
  ],
);

export const chores = snakeCase.table(
  'chores',
  {
    id: id(),
    roomId: uuid()
      .notNull()
      .references(() => rooms.id),
    rotationId: uuid(),
    periodStart: date(),
    assignedByMemberId: uuid().notNull(),
    assigneeMemberId: uuid(),
    title: text().notNull(),
    description: text(),
    priority: chorePriority().notNull().default('NORMAL'),
    dueAt: timestamptz().notNull(),
    status: choreStatus().notNull().default('TODO'),
    createdAt: timestamptz().notNull().defaultNow(),
    deletedAt: timestamptz(),
  },
  (t) => [
    unique('chores_room_id_id_key').on(t.roomId, t.id),
    foreignKey({
      name: 'chores_rotation_fk',
      columns: [t.roomId, t.rotationId],
      foreignColumns: [choreRotations.roomId, choreRotations.id],
    }),
    foreignKey({
      name: 'chores_assigner_fk',
      columns: [t.roomId, t.assignedByMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'chores_assignee_fk',
      columns: [t.roomId, t.assigneeMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    unique('chores_rotation_period_key').on(t.rotationId, t.periodStart),
    index('chores_my_chores_idx')
      .on(t.roomId, t.assigneeMemberId, t.status, t.dueAt)
      .where(sql`${t.deletedAt} is null`),
    index('chores_todo_deadline_idx')
      .on(t.dueAt)
      .where(sql`${is(t.status, 'TODO')} and ${t.deletedAt} is null`),
    check('chores_title_nonblank', nonBlank(t.title)),
    check('chores_generated', setTogether(t.rotationId, t.periodStart)),
  ],
);

export const choreSubmissions = snakeCase.table(
  'chore_submissions',
  {
    id: id(),
    roomId: uuid().notNull(),
    choreId: uuid().notNull(),
    submittedByMemberId: uuid().notNull(),
    photoFileId: uuid().notNull(),
    reviewerMemberId: uuid(),
    status: requestStatus().notNull().default('PENDING'),
    note: text(),
    reviewNote: text(),
    submittedAt: timestamptz().notNull().defaultNow(),
    expiresAt: timestamptz(),
    resolvedAt: timestamptz(),
  },
  (t) => [
    foreignKey({
      name: 'chore_submissions_chore_fk',
      columns: [t.roomId, t.choreId],
      foreignColumns: [chores.roomId, chores.id],
    }),
    foreignKey({
      name: 'chore_submissions_submitter_fk',
      columns: [t.roomId, t.submittedByMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'chore_submissions_reviewer_fk',
      columns: [t.roomId, t.reviewerMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'chore_submissions_photo_fk',
      columns: [t.roomId, t.photoFileId],
      foreignColumns: [files.roomId, files.id],
    }),
    uniqueIndex('chore_submissions_one_pending')
      .on(t.choreId)
      .where(is(t.status, 'PENDING')),
    uniqueIndex('chore_submissions_one_approved')
      .on(t.choreId)
      .where(is(t.status, 'APPROVED')),
    index('chore_submissions_history_idx').on(t.choreId, t.submittedAt.desc()),
    index('chore_submissions_report_idx').on(
      t.roomId,
      t.submittedByMemberId,
      t.submittedAt.desc(),
    ),
    check(
      'chore_submissions_resolution',
      resolvedWhenNotPending(t.status, t.resolvedAt),
    ),
    check(
      'chore_submissions_reviewer',
      sql`not ${isIn(t.status, ['APPROVED', 'REJECTED'])} or ${t.reviewerMemberId} is not null`,
    ),
    check(
      'chore_submissions_redo_note',
      sql`${t.status} <> 'REJECTED' or ${nonBlank(t.reviewNote)}`,
    ),
    check(
      'chore_submissions_expiry',
      sql`(${t.expiresAt} is null or ${t.expiresAt} > ${t.submittedAt})
        and (${t.status} <> 'EXPIRED' or (${t.expiresAt} is not null and ${t.resolvedAt} >= ${t.expiresAt}))`,
    ),
  ],
);

export const choreSwapRequests = snakeCase.table(
  'chore_swap_requests',
  {
    id: id(),
    roomId: uuid().notNull(),
    requesterMemberId: uuid().notNull(),
    recipientMemberId: uuid().notNull(),
    offeredChoreId: uuid().notNull(),
    requestedChoreId: uuid().notNull(),
    message: text(),
    status: requestStatus().notNull().default('PENDING'),
    requestedAt: timestamptz().notNull().defaultNow(),
    expiresAt: timestamptz().notNull(),
    resolvedAt: timestamptz(),
  },
  (t) => [
    foreignKey({
      name: 'chore_swaps_requester_fk',
      columns: [t.roomId, t.requesterMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'chore_swaps_recipient_fk',
      columns: [t.roomId, t.recipientMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'chore_swaps_offered_fk',
      columns: [t.roomId, t.offeredChoreId],
      foreignColumns: [chores.roomId, chores.id],
    }),
    foreignKey({
      name: 'chore_swaps_requested_fk',
      columns: [t.roomId, t.requestedChoreId],
      foreignColumns: [chores.roomId, chores.id],
    }),
    uniqueIndex('chore_swaps_one_pending_pair')
      .on(
        sql`least(${t.offeredChoreId}, ${t.requestedChoreId})`,
        sql`greatest(${t.offeredChoreId}, ${t.requestedChoreId})`,
      )
      .where(is(t.status, 'PENDING')),
    index('chore_swaps_inbox_idx')
      .on(t.roomId, t.recipientMemberId, t.requestedAt.desc())
      .where(is(t.status, 'PENDING')),
    index('chore_swaps_offered_idx').on(t.offeredChoreId),
    index('chore_swaps_requested_idx').on(t.requestedChoreId),
    index('chore_swaps_expiry_idx')
      .on(t.expiresAt)
      .where(is(t.status, 'PENDING')),
    check(
      'chore_swaps_members_differ',
      sql`${t.requesterMemberId} <> ${t.recipientMemberId}`,
    ),
    check(
      'chore_swaps_chores_differ',
      sql`${t.offeredChoreId} <> ${t.requestedChoreId}`,
    ),
    check('chore_swaps_expiry', sql`${t.expiresAt} > ${t.requestedAt}`),
    check(
      'chore_swaps_resolution',
      resolvedWhenNotPending(t.status, t.resolvedAt),
    ),
  ],
);

export const shoppingItems = snakeCase.table(
  'shopping_items',
  {
    id: id(),
    roomId: uuid()
      .notNull()
      .references(() => rooms.id),
    name: text().notNull(),
    origin: shoppingOrigin().notNull().default('MANUAL'),
    addedByMemberId: uuid(),
    createdAt: timestamptz().notNull().defaultNow(),
    claimedByMemberId: uuid(),
    boughtByMemberId: uuid(),
    boughtAt: timestamptz(),
    status: shoppingStatus().notNull().default('NEEDED'),
    price: money(),
    expenseId: uuid().unique(),
    inventoryItemId: uuid(),
  },
  (t) => [
    unique('shopping_items_room_id_id_key').on(t.roomId, t.id),
    // Target of the stock movement FK (room, inventory item, purchase).
    unique('shopping_items_room_item_id_key').on(
      t.roomId,
      t.inventoryItemId,
      t.id,
    ),
    foreignKey({
      name: 'shopping_items_adder_fk',
      columns: [t.roomId, t.addedByMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'shopping_items_claimer_fk',
      columns: [t.roomId, t.claimedByMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'shopping_items_buyer_fk',
      columns: [t.roomId, t.boughtByMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'shopping_items_inventory_fk',
      columns: [t.roomId, t.inventoryItemId],
      foreignColumns: [inventoryItems.roomId, inventoryItems.id],
    }),
    uniqueIndex('shopping_items_one_open_per_item')
      .on(t.roomId, t.inventoryItemId)
      .where(
        sql`${t.inventoryItemId} is not null and ${isIn(t.status, ['NEEDED', 'CLAIMED'])}`,
      ),
    index('shopping_items_list_idx').on(t.roomId, t.status, t.createdAt.desc()),
    check('shopping_items_name_nonblank', nonBlank(t.name)),
    check(
      'shopping_items_origin',
      sql`(${is(t.origin, 'MANUAL')} and ${t.addedByMemberId} is not null)
        or (${is(t.origin, 'LOW_STOCK')} and ${t.inventoryItemId} is not null and ${t.addedByMemberId} is null)`,
    ),
    check(
      'shopping_items_claim',
      sql`(${t.status} <> 'NEEDED' or ${t.claimedByMemberId} is null)
        and (${t.status} <> 'CLAIMED' or ${t.claimedByMemberId} is not null)`,
    ),
    check(
      'shopping_items_purchase',
      sql`(${is(t.status, 'BOUGHT')} and ${t.boughtByMemberId} is not null and ${t.boughtAt} is not null and ${t.price} is not null and ${t.price} >= 0)
        or (${t.status} <> 'BOUGHT' and ${t.boughtByMemberId} is null and ${t.boughtAt} is null and ${t.price} is null and ${t.expenseId} is null)`,
    ),
  ],
);

export const stockMovements = snakeCase.table(
  'stock_movements',
  {
    id: id(),
    roomId: uuid().notNull(),
    itemId: uuid().notNull(),
    memberId: uuid().notNull(),
    shoppingItemId: uuid().unique(),
    // Negative means usage.
    delta: numeric({ precision: 15, scale: 3 }).notNull(),
    note: text(),
    createdAt: timestamptz().notNull().defaultNow(),
  },
  (t) => [
    foreignKey({
      name: 'stock_movements_item_fk',
      columns: [t.roomId, t.itemId],
      foreignColumns: [inventoryItems.roomId, inventoryItems.id],
    }),
    foreignKey({
      name: 'stock_movements_member_fk',
      columns: [t.roomId, t.memberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'stock_movements_purchase_fk',
      columns: [t.roomId, t.itemId, t.shoppingItemId],
      foreignColumns: [
        shoppingItems.roomId,
        shoppingItems.inventoryItemId,
        shoppingItems.id,
      ],
    }),
    index('stock_movements_history_idx').on(
      t.itemId,
      t.createdAt.desc(),
      t.id.desc(),
    ),
    check('stock_movements_delta_nonzero', sql`${t.delta} <> 0`),
    check(
      'stock_movements_purchase_positive',
      sql`${t.shoppingItemId} is null or ${t.delta} > 0`,
    ),
  ],
);
