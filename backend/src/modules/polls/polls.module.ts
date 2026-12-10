import { Module } from '@nestjs/common';
import { ChatModule } from '../chat/chat.module.js';
import { MembersModule } from '../members/members.module.js';
import { PollsController } from './polls.controller.js';
import { PollsService } from './polls.service.js';

@Module({
  imports: [ChatModule, MembersModule],
  controllers: [PollsController],
  providers: [PollsService],
})
export class PollsModule {}
