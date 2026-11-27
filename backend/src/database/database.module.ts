import { Module } from '@nestjs/common';
import { ConfigService } from '@nestjs/config';
import { DrizzleModule } from '@nestjs/drizzle';
import { drizzle } from 'drizzle-orm/node-postgres';
import type { EnvironmentVariables } from '../config/env.validation.js';
import { relations } from './relations.js';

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
        connection: config.get('DATABASE_URL', { infer: true }),
        relations,
      }),
    }),
  ],
})
export class DatabaseModule {}
