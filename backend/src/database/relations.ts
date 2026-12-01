import { defineRelations } from 'drizzle-orm';
import * as schema from './schema/index.js';

/**
 * Relations for `db.query.*`. Declare them here as tables are added, e.g.
 * `expenses: { splits: r.many.expenseSplits() }`.
 */
export const relations = defineRelations(schema, () => ({}));
