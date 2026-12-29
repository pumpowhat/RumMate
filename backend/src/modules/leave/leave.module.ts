import { Module } from '@nestjs/common';
import { ChatModule } from '../chat/chat.module.js';
import { MembersModule } from '../members/members.module.js';
import { LeaveController } from './leave.controller.js';
import { LeaveService } from './leave.service.js';

@Module({
  imports: [ChatModule, MembersModule],
  controllers: [LeaveController],
  providers: [LeaveService],
})
export class LeaveModule {}
