import { Module } from '@nestjs/common';
import { ChatModule } from '../chat/chat.module.js';
import { MembersModule } from '../members/members.module.js';
import { AdminUsersService } from './admin-users.service.js';
import {
  AdminController,
  ContentReportsController,
} from './admin.controller.js';
import { ContentReportsService } from './content-reports.service.js';

@Module({
  imports: [ChatModule, MembersModule],
  controllers: [AdminController, ContentReportsController],
  providers: [AdminUsersService, ContentReportsService],
})
export class AdminModule {}
