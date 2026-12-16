import { Module } from '@nestjs/common';
import { ChatModule } from '../chat/chat.module.js';
import { MembersModule } from '../members/members.module.js';
import {
  BankAccountController,
  PaymentActionsController,
  RoomPaymentsController,
} from './payments.controller.js';
import { PaymentsService } from './payments.service.js';

@Module({
  imports: [ChatModule, MembersModule],
  controllers: [
    RoomPaymentsController,
    PaymentActionsController,
    BankAccountController,
  ],
  providers: [PaymentsService],
})
export class PaymentsModule {}
