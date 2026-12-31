import { Module } from '@nestjs/common';
import { ChatModule } from '../chat/chat.module.js';
import { ExpensesModule } from '../expenses/expenses.module.js';
import { MembersModule } from '../members/members.module.js';
import { NotificationsModule } from '../notifications/notifications.module.js';
import { ShoppingController } from './shopping.controller.js';
import { ShoppingService } from './shopping.service.js';

@Module({
  imports: [MembersModule, ExpensesModule, ChatModule, NotificationsModule],
  controllers: [ShoppingController],
  providers: [ShoppingService],
})
export class ShoppingModule {}
