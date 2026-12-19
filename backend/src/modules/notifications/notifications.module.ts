import { Global, Module } from '@nestjs/common';
import { MembersModule } from '../members/members.module.js';
import { FcmPushSender } from './fcm-push-sender.js';
import {
  MyNotificationsController,
  RoomBadgesController,
} from './notifications.controller.js';
import { NotificationsService } from './notifications.service.js';
import { PUSH_SENDER } from './push-sender.js';

/** Global, so any feature module can notify without importing it. */
@Global()
@Module({
  imports: [MembersModule],
  controllers: [MyNotificationsController, RoomBadgesController],
  providers: [
    NotificationsService,
    { provide: PUSH_SENDER, useClass: FcmPushSender },
  ],
  exports: [NotificationsService],
})
export class NotificationsModule {}
