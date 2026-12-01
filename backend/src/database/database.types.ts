import type { NodePgDatabase } from 'drizzle-orm/node-postgres';
import type { relations } from './relations.js';

/** The app's database, injected with `@InjectDrizzle()`. */
export type Database = NodePgDatabase<typeof relations>;

/**
 * The `tx` handle passed to `db.transaction(async (tx) => ...)`. Services that
 * take part in a caller's transaction accept it as a parameter.
 */
export type Transaction = Parameters<Parameters<Database['transaction']>[0]>[0];
