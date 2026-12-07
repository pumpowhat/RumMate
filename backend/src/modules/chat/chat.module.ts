import { Module } from '@nestjs/common';
import { MembersModule } from '../members/members.module.js';
import {
  MessageActionsController,
  RoomMessagesController,
} from './chat.controller.js';
import { ChatService } from './chat.service.js';

@Module({
  imports: [MembersModule],
  controllers: [RoomMessagesController, MessageActionsController],
  providers: [ChatService],
})
export class ChatModule {}
