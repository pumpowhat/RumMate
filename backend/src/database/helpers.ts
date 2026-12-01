import { sql, type SQL } from 'drizzle-orm';
import type { AnyPgColumn } from 'drizzle-orm/pg-core';

/**
 * SQL helpers for CHECK constraints and partial indexes in `schema/`.
 * They render column references, so the generated SQL stays readable.
 */

/** `col` is not null and has a non-whitespace character. */
export const nonBlank = (col: AnyPgColumn): SQL =>
  sql`btrim(coalesce(${col}, '')) <> ''`;

/** `col IN ('A', 'B')` for enum values. */
export const isIn = (col: AnyPgColumn, values: readonly string[]): SQL =>
  sql`${col} in (${sql.join(
    values.map((v) => sql.raw(`'${v}'`)),
    sql`, `,
  )})`;

/** `col = 'A'` for an enum value. */
export const is = (col: AnyPgColumn, value: string): SQL =>
  sql`${col} = ${sql.raw(`'${value}'`)}`;

/** `(a IS NULL) = (b IS NULL)`: both set or both unset. */
export const setTogether = (a: AnyPgColumn, b: AnyPgColumn): SQL =>
  sql`(${a} is null) = (${b} is null)`;

/** A request's resolution time is set exactly when it left `PENDING`. */
export const resolvedWhenNotPending = (
  status: AnyPgColumn,
  resolvedAt: AnyPgColumn,
): SQL => sql`(${status} = 'PENDING') = (${resolvedAt} is null)`;
