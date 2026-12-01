/**
 * Every table of the app, re-exported from one file per domain (README §6).
 * Drizzle Kit reads this file to generate migrations, and `relations.ts` reads
 * it to build the relational query API.
 *
 * Table names are plural snake_case (`ROOM_MEMBER` in the ERD is
 * `room_members`). Domain files and owners (docs/PHANCONG.md, RUM-9):
 * - identity.ts, files.ts, collaboration.ts, inventory.ts: Nhật
 * - rooms.ts, board.ts, utilities.ts, household.ts: Khang
 * - stays.ts, finance.ts, admin.ts: Nghĩa
 *
 * Constraints Drizzle cannot express (deferrable FKs, `SET NULL (column)`
 * FKs, the absence exclusion constraint and the constraint triggers) are in
 * the custom migration `drizzle/*_constraints/migration.sql`.
 */
export * from './enums.js';
export * from './identity.js';
export * from './rooms.js';
export * from './files.js';
export * from './stays.js';
export * from './finance.js';
export * from './collaboration.js';
export * from './board.js';
export * from './utilities.js';
export * from './household.js';
export * from './inventory.js';
export * from './admin.js';
