import { Module } from '@nestjs/common';
import { ChatModule } from '../chat/chat.module.js';
import { MembersModule } from '../members/members.module.js';
import {
  InviteCodesController,
  JoinRequestsController,
  RoomInvitesController,
} from './invites.controller.js';
import { InvitesService } from './invites.service.js';
import { JoinRequestsService } from './join-requests.service.js';

@Module({
  imports: [ChatModule, MembersModule],
  controllers: [
    RoomInvitesController,
    InviteCodesController,
    JoinRequestsController,
  ],
  providers: [InvitesService, JoinRequestsService],
})
export class InvitesModule {}
