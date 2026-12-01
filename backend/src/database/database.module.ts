import { Module } from '@nestjs/common';
import { ConfigService } from '@nestjs/config';
import { DrizzleModule } from '@nestjs/drizzle';
import { drizzle } from 'drizzle-orm/node-postgres';
import type { EnvironmentVariables } from '../config/env.validation.js';
import { relations } from './relations.js';

/** Longest wait for a pooled connection. */
export const DB_CONNECT_TIMEOUT_MS = 5_000;
/** Longest query, enforced by the client and by PostgreSQL. */
export const DB_QUERY_TIMEOUT_MS = 15_000;

/**
 * Registers the PostgreSQL connection pool. Inject it anywhere with
 * `@InjectDrizzle() private readonly db: Database`.
 */
@Module({
  imports: [
    DrizzleModule.forRootAsync({
      inject: [ConfigService],
      useFactory: (config: ConfigService<EnvironmentVariables, true>) => ({
        drizzle,
        connection: {
          connectionString: config.get('DATABASE_URL', { infer: true }),
          // node-postgres waits forever by default. Fail instead, so a stuck
          // database turns into errors (and a 503 on /health), not hung requests.
          connectionTimeoutMillis: DB_CONNECT_TIMEOUT_MS,
          query_timeout: DB_QUERY_TIMEOUT_MS,
          statement_timeout: DB_QUERY_TIMEOUT_MS,
        },
        relations,
      }),
    }),
  ],
})
export class DatabaseModule {}
