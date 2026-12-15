import { Module } from '@nestjs/common';
import { ChatModule } from '../chat/chat.module.js';
import { ExpensesModule } from '../expenses/expenses.module.js';
import { FilesModule } from '../files/files.module.js';
import { MembersModule } from '../members/members.module.js';
import { GeminiReceiptReader } from './gemini-receipt-reader.js';
import { RECEIPT_READER } from './receipt-reader.js';
import {
  ReceiptActionsController,
  RoomReceiptsController,
} from './receipts.controller.js';
import { ReceiptsService } from './receipts.service.js';

@Module({
  imports: [MembersModule, FilesModule, ExpensesModule, ChatModule],
  controllers: [RoomReceiptsController, ReceiptActionsController],
  providers: [
    ReceiptsService,
    { provide: RECEIPT_READER, useClass: GeminiReceiptReader },
  ],
})
export class ReceiptsModule {}
