import { sql } from 'drizzle-orm';
import {
  check,
  date,
  foreignKey,
  index,
  numeric,
  snakeCase,
  text,
  unique,
  uniqueIndex,
  uuid,
} from 'drizzle-orm/pg-core';
import { id, timestamptz } from '../columns.js';
import { is, isIn, nonBlank, setTogether } from '../helpers.js';
import { assetCondition, assetLoanStatus } from './enums.js';
import { roomMembers, rooms } from './rooms.js';

/**
 * README §6.3 stock and assets (F24). Owner: Nhật. `stock_movements` sits
 * in household.ts next to `shopping_items`, which it references. The asset
 * photo FK (SET NULL) is in the custom constraints migration.
 */

export const inventoryItems = snakeCase.table(
  'inventory_items',
  {
    id: id(),
    roomId: uuid()
      .notNull()
      .references(() => rooms.id),
    name: text().notNull(),
    unit: text().notNull(),
    quantity: numeric({ precision: 15, scale: 3 }).notNull().default('0'),
    minQuantity: numeric({ precision: 15, scale: 3 }).notNull().default('0'),
    capacity: numeric({ precision: 15, scale: 3 }),
    createdAt: timestamptz().notNull().defaultNow(),
    archivedAt: timestamptz(),
  },
  (t) => [
    unique('inventory_items_room_id_id_key').on(t.roomId, t.id),
    index('inventory_items_active_idx')
      .on(t.roomId, t.name, t.id)
      .where(sql`${t.archivedAt} is null`),
    check('inventory_items_name_nonblank', nonBlank(t.name)),
    check('inventory_items_unit_nonblank', nonBlank(t.unit)),
    check(
      'inventory_items_quantities',
      sql`${t.quantity} >= 0 and ${t.minQuantity} >= 0`,
    ),
    check(
      'inventory_items_capacity',
      sql`${t.capacity} is null or ${t.capacity} > 0`,
    ),
  ],
);

export const assets = snakeCase.table(
  'assets',
  {
    id: id(),
    roomId: uuid()
      .notNull()
      .references(() => rooms.id),
    name: text().notNull(),
    // Null means shared property.
    ownerMemberId: uuid(),
    photoFileId: uuid(),
    location: text(),
    condition: assetCondition().notNull().default('GOOD'),
    createdAt: timestamptz().notNull().defaultNow(),
    archivedAt: timestamptz(),
  },
  (t) => [
    unique('assets_room_id_id_key').on(t.roomId, t.id),
    foreignKey({
      name: 'assets_owner_fk',
      columns: [t.roomId, t.ownerMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    index('assets_owner_filter_idx')
      .on(t.roomId, t.ownerMemberId, t.condition, t.id)
      .where(sql`${t.archivedAt} is null`),
    index('assets_condition_filter_idx')
      .on(t.roomId, t.condition, t.id)
      .where(sql`${t.archivedAt} is null`),
    check('assets_name_nonblank', nonBlank(t.name)),
  ],
);

export const assetLoans = snakeCase.table(
  'asset_loans',
  {
    id: id(),
    roomId: uuid().notNull(),
    assetId: uuid().notNull(),
    borrowerMemberId: uuid().notNull(),
    decidedByMemberId: uuid(),
    status: assetLoanStatus().notNull().default('PENDING'),
    requestedAt: timestamptz().notNull().defaultNow(),
    dueOn: date().notNull(),
    decidedAt: timestamptz(),
    returnRequestedAt: timestamptz(),
    returnConfirmedByMemberId: uuid(),
    returnedAt: timestamptz(),
  },
  (t) => [
    foreignKey({
      name: 'asset_loans_asset_fk',
      columns: [t.roomId, t.assetId],
      foreignColumns: [assets.roomId, assets.id],
    }),
    foreignKey({
      name: 'asset_loans_borrower_fk',
      columns: [t.roomId, t.borrowerMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'asset_loans_decider_fk',
      columns: [t.roomId, t.decidedByMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'asset_loans_return_confirmer_fk',
      columns: [t.roomId, t.returnConfirmedByMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    uniqueIndex('asset_loans_one_pending_request')
      .on(t.assetId, t.borrowerMemberId)
      .where(is(t.status, 'PENDING')),
    uniqueIndex('asset_loans_one_active_loan')
      .on(t.assetId)
      .where(isIn(t.status, ['BORROWED', 'RETURN_PENDING'])),
    index('asset_loans_requests_idx').on(
      t.roomId,
      t.status,
      t.requestedAt.desc(),
    ),
    index('asset_loans_borrower_idx').on(
      t.roomId,
      t.borrowerMemberId,
      t.status,
      t.dueOn,
    ),
    check(
      'asset_loans_decision',
      sql`(${is(t.status, 'PENDING')}) = (${t.decidedAt} is null)
        and ${setTogether(t.decidedAt, t.decidedByMemberId)}`,
    ),
    check(
      'asset_loans_return_request',
      sql`(${isIn(t.status, ['RETURN_PENDING', 'RETURNED'])}) = (${t.returnRequestedAt} is not null)`,
    ),
    check(
      'asset_loans_return_confirmation',
      sql`(${is(t.status, 'RETURNED')}) = (${t.returnedAt} is not null)
        and ${setTogether(t.returnedAt, t.returnConfirmedByMemberId)}`,
    ),
    check(
      'asset_loans_chronology',
      sql`(${t.decidedAt} is null or ${t.decidedAt} >= ${t.requestedAt})
        and (${t.returnRequestedAt} is null or ${t.returnRequestedAt} >= ${t.decidedAt})
        and (${t.returnedAt} is null or ${t.returnedAt} >= ${t.returnRequestedAt})`,
    ),
  ],
);
