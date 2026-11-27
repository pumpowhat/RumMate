import { Injectable, ServiceUnavailableException } from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { sql } from 'drizzle-orm';
import type { Database } from './database/database.types.js';

export interface HealthStatus {
  status: 'ok';
  database: 'up';
}

@Injectable()
export class AppService {
  constructor(@InjectDrizzle() private readonly db: Database) {}

  async checkHealth(): Promise<HealthStatus> {
    try {
      await this.db.execute(sql`select 1`);
    } catch {
      throw new ServiceUnavailableException('Database is unreachable');
    }
    return { status: 'ok', database: 'up' };
  }
}
