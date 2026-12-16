import { Module } from '@nestjs/common';
import { ConfigService } from '@nestjs/config';
import { ThrottlerModule } from '@nestjs/throttler';
import type { EnvironmentVariables } from '../../config/env.validation.js';
import { ChatModule } from '../chat/chat.module.js';
import { ExpensesModule } from '../expenses/expenses.module.js';
import { FilesModule } from '../files/files.module.js';
import { MembersModule } from '../members/members.module.js';
import { GeminiReceiptReader } from './gemini-receipt-reader.js';
import { RECEIPT_READER } from './receipt-reader.js';
import {
  RECEIPT_ROOM_THROTTLER,
  RECEIPT_USER_THROTTLER,
  ReceiptScanThrottlerGuard,
} from './receipt-scan-throttler.guard.js';
import {
  ReceiptActionsController,
  RoomReceiptsController,
} from './receipts.controller.js';
import { ReceiptsService } from './receipts.service.js';

@Module({
  imports: [
    MembersModule,
    FilesModule,
    ExpensesModule,
    ChatModule,
    ThrottlerModule.forRootAsync({
      inject: [ConfigService],
      useFactory: (config: ConfigService<EnvironmentVariables, true>) => ({
        errorMessage: 'Too many receipt scan requests',
        throttlers: [
          {
            name: RECEIPT_USER_THROTTLER,
            ttl: 60_000,
            limit: config.get('RECEIPT_SCAN_LIMIT_PER_MINUTE', { infer: true }),
          },
          {
            name: RECEIPT_ROOM_THROTTLER,
            ttl: 3_600_000,
            limit: config.get('RECEIPT_SCAN_LIMIT_PER_HOUR', { infer: true }),
          },
        ],
      }),
    }),
  ],
  controllers: [RoomReceiptsController, ReceiptActionsController],
  providers: [
    ReceiptsService,
    ReceiptScanThrottlerGuard,
    { provide: RECEIPT_READER, useClass: GeminiReceiptReader },
  ],
})
export class ReceiptsModule {}
