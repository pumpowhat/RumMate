import { Injectable, ServiceUnavailableException } from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { sql } from 'drizzle-orm';
import type { Database } from './database/database.types.js';

export interface HealthStatus {
  status: 'ok';
  database: 'up';
}

/** /health answers 503 within this time when the database hangs. */
export const HEALTH_TIMEOUT_MS = 2_000;

@Injectable()
export class AppService {
  constructor(@InjectDrizzle() private readonly db: Database) {}

  async checkHealth(): Promise<HealthStatus> {
    let timer: NodeJS.Timeout | undefined;
    const deadline = new Promise<never>((_, reject) => {
      timer = setTimeout(
        () => reject(new Error('Health check timed out')),
        HEALTH_TIMEOUT_MS,
      );
    });
    try {
      // The pool's own timeouts end the query later; the probe answers now.
      await Promise.race([this.db.execute(sql`select 1`), deadline]);
    } catch {
      throw new ServiceUnavailableException('Database is unreachable');
    } finally {
      clearTimeout(timer);
    }
    return { status: 'ok', database: 'up' };
  }
}
