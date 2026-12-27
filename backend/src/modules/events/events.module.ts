import { Module } from '@nestjs/common';
import { ChatModule } from '../chat/chat.module.js';
import { MembersModule } from '../members/members.module.js';
import { EventsController } from './events.controller.js';
import { EventsJobsService } from './events-jobs.service.js';
import { EventsService } from './events.service.js';

@Module({
  imports: [MembersModule, ChatModule],
  controllers: [EventsController],
  providers: [EventsService, EventsJobsService],
  exports: [EventsService],
})
export class EventsModule {}
