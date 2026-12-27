import { Module } from '@nestjs/common';
import { ChatModule } from '../chat/chat.module.js';
import { MembersModule } from '../members/members.module.js';
import { FundController } from './fund.controller.js';
import { FundService } from './fund.service.js';

@Module({
  imports: [ChatModule, MembersModule],
  controllers: [FundController],
  providers: [FundService],
})
export class FundModule {}
