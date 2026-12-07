import { Inject, Injectable, Logger } from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { Cron } from '@nestjs/schedule';
import { sql, type SQL } from 'drizzle-orm';
import type { Database } from '../../database/database.types.js';
import { StorageService } from './storage.service.js';

/** Uploads younger than this may still be about to be attached. */
export const UNUSED_FILE_GRACE_HOURS = 24;
const BATCH_SIZE = 500;

interface FileReference {
  table: string;
  column: string;
}

/**
 * Deletes uploads that nothing references once they are a day old
 * (README §6.3: retain referenced files, clean up unused objects).
 *
 * The referencing columns come from the foreign keys to `files.id`, so a
 * table added later is covered without changing this job.
 */
@Injectable()
export class FilesCleanupService {
  private readonly logger = new Logger(FilesCleanupService.name);
  private references?: Promise<FileReference[]>;

  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(StorageService) private readonly storage: StorageService,
  ) {}

  @Cron('0 30 3 * * *', {
    name: 'delete-unused-files',
    timeZone: 'Asia/Ho_Chi_Minh',
  })
  async run(): Promise<void> {
    try {
      const deleted = await this.deleteUnused();
      if (deleted > 0) this.logger.log(`Deleted ${deleted} unused files`);
    } catch (error) {
      this.logger.error(error);
    }
  }

  /** Deletes every unused file older than the grace period. */
  async deleteUnused(now = new Date()): Promise<number> {
    let total = 0;
    for (;;) {
      const keys = await this.deleteBatch(now);
      total += keys.length;
      for (const key of keys) {
        await this.storage
          .remove(key)
          .catch((error: unknown) => this.logger.error(error));
      }
      if (keys.length < BATCH_SIZE) return total;
    }
  }

  private async deleteBatch(now: Date): Promise<string[]> {
    const unused = await this.unusedCondition();
    const cutoff = new Date(
      now.getTime() - UNUSED_FILE_GRACE_HOURS * 60 * 60 * 1000,
    );
    return this.db.transaction(async (tx) => {
      // A transaction that is attaching a file holds a key-share lock on
      // its row, so SKIP LOCKED leaves it alone; once locked here, no new
      // reference can commit until this transaction ends.
      const candidates = await tx.execute<{ id: string }>(sql`
        select f.id from files f
        where f.created_at < ${cutoff} and ${unused}
        order by f.created_at
        limit ${BATCH_SIZE}
        for update skip locked`);
      const ids = candidates.rows.map((r) => r.id);
      if (ids.length === 0) return [];
      // Check again with a fresh snapshot: a reference may have committed
      // between the first snapshot and taking the lock. Deleting a file
      // that is still used would null an ON DELETE SET NULL reference.
      const deleted = await tx.execute<{ storage_key: string }>(sql`
        delete from files f
        where f.id in ${ids} and ${unused}
        returning f.storage_key`);
      return deleted.rows.map((r) => r.storage_key);
    });
  }

  private async unusedCondition(): Promise<SQL> {
    this.references ??= this.loadReferences().catch((error: unknown) => {
      this.references = undefined;
      throw error;
    });
    const references = await this.references;
    if (references.length === 0) return sql`true`;
    return sql.join(
      references.map(
        ({ table, column }) =>
          sql`not exists (select 1 from ${sql.identifier(table)} r where r.${sql.identifier(column)} = f.id)`,
      ),
      sql` and `,
    );
  }

  private async loadReferences(): Promise<FileReference[]> {
    const { rows } = await this.db.execute<FileReference>(sql`
      select c.conrelid::regclass::text as "table", a.attname as "column"
      from pg_constraint c
      cross join lateral unnest(c.conkey, c.confkey) as k(col, fcol)
      join pg_attribute a on a.attrelid = c.conrelid and a.attnum = k.col
      join pg_attribute fa on fa.attrelid = c.confrelid and fa.attnum = k.fcol
      where c.contype = 'f'
        and c.confrelid = 'files'::regclass
        and fa.attname = 'id'
      order by 1, 2`);
    return rows.map(({ table, column }) => ({
      // regclass text may be quoted; sql.identifier adds its own quotes.
      table: table.replace(/^"|"$/g, ''),
      column,
    }));
  }
}
