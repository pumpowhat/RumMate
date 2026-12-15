import { Module } from '@nestjs/common';
import { ChatModule } from '../chat/chat.module.js';
import { MembersModule } from '../members/members.module.js';
import { ChoresController } from './chores.controller.js';
import { ChoresService } from './chores.service.js';

@Module({
  imports: [ChatModule, MembersModule],
  controllers: [ChoresController],
  providers: [ChoresService],
})
export class ChoresModule {}
