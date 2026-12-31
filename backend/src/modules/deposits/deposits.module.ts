import { Module } from '@nestjs/common';
import { ChatModule } from '../chat/chat.module.js';
import { MembersModule } from '../members/members.module.js';
import { DepositsController } from './deposits.controller.js';
import { DepositsService } from './deposits.service.js';

@Module({
  imports: [ChatModule, MembersModule],
  controllers: [DepositsController],
  providers: [DepositsService],
})
export class DepositsModule {}
