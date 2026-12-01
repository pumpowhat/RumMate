import { sql } from 'drizzle-orm';
import {
  check,
  date,
  foreignKey,
  integer,
  numeric,
  primaryKey,
  snakeCase,
  unique,
  uuid,
} from 'drizzle-orm/pg-core';
import { id, money, timestamptz } from '../columns.js';
import { is } from '../helpers.js';
import { pricingMode, utilityKind } from './enums.js';
import { files } from './files.js';
import { roomMembers, rooms } from './rooms.js';

/**
 * README §6.2 electricity and water (F15). Owner: Khang. Tier continuity is
 * a constraint trigger, and the expense FK (SET NULL) is in the custom
 * constraints migration.
 */

export const utilityTariffs = snakeCase.table(
  'utility_tariffs',
  {
    id: id(),
    roomId: uuid()
      .notNull()
      .references(() => rooms.id),
    kind: utilityKind().notNull(),
    pricingMode: pricingMode().notNull(),
    effectiveFrom: date().notNull(),
    flatUnitPrice: money(),
  },
  (t) => [
    unique('utility_tariffs_version_key').on(t.roomId, t.kind, t.effectiveFrom),
    unique('utility_tariffs_room_kind_id_key').on(t.roomId, t.kind, t.id),
    check(
      'utility_tariffs_flat_price',
      sql`(${is(t.pricingMode, 'FLAT')} and ${t.flatUnitPrice} is not null and ${t.flatUnitPrice} >= 0)
        or (${is(t.pricingMode, 'TIERED')} and ${t.flatUnitPrice} is null)`,
    ),
  ],
);

export const utilityTariffTiers = snakeCase.table(
  'utility_tariff_tiers',
  {
    tariffId: uuid()
      .notNull()
      .references(() => utilityTariffs.id, { onDelete: 'cascade' }),
    tierNumber: integer().notNull(),
    lowerUsage: numeric({ precision: 15, scale: 3 }).notNull(),
    upperUsage: numeric({ precision: 15, scale: 3 }),
    unitPrice: money().notNull(),
  },
  (t) => [
    primaryKey({ columns: [t.tariffId, t.tierNumber] }),
    check('utility_tariff_tiers_number', sql`${t.tierNumber} >= 1`),
    check('utility_tariff_tiers_lower', sql`${t.lowerUsage} >= 0`),
    check(
      'utility_tariff_tiers_upper',
      sql`${t.upperUsage} is null or ${t.upperUsage} > ${t.lowerUsage}`,
    ),
    check('utility_tariff_tiers_price', sql`${t.unitPrice} >= 0`),
  ],
);

export const meterReadings = snakeCase.table(
  'meter_readings',
  {
    id: id(),
    roomId: uuid().notNull(),
    kind: utilityKind().notNull(),
    tariffId: uuid().notNull(),
    periodStart: date().notNull(),
    startIndex: numeric({ precision: 15, scale: 3 }).notNull(),
    endIndex: numeric({ precision: 15, scale: 3 }).notNull(),
    photoFileId: uuid().notNull(),
    recordedByMemberId: uuid().notNull(),
    recordedAt: timestamptz().notNull().defaultNow(),
    photoTakenAt: timestamptz(),
    amount: money().notNull(),
    expenseId: uuid().unique(),
  },
  (t) => [
    foreignKey({
      name: 'meter_readings_tariff_fk',
      columns: [t.roomId, t.kind, t.tariffId],
      foreignColumns: [
        utilityTariffs.roomId,
        utilityTariffs.kind,
        utilityTariffs.id,
      ],
    }),
    foreignKey({
      name: 'meter_readings_photo_fk',
      columns: [t.roomId, t.photoFileId],
      foreignColumns: [files.roomId, files.id],
    }),
    foreignKey({
      name: 'meter_readings_recorder_fk',
      columns: [t.roomId, t.recordedByMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    unique('meter_readings_period_key').on(t.roomId, t.kind, t.periodStart),
    check(
      'meter_readings_period_month',
      sql`extract(day from ${t.periodStart}) = 1`,
    ),
    check('meter_readings_start_index', sql`${t.startIndex} >= 0`),
    check('meter_readings_end_index', sql`${t.endIndex} >= ${t.startIndex}`),
    check(
      'meter_readings_amount',
      sql`${t.amount} >= 0 and (${t.endIndex} > ${t.startIndex} or ${t.amount} = 0)`,
    ),
  ],
);
