import { Module } from '@nestjs/common';
import { ChatModule } from '../chat/chat.module.js';
import { FileSigningModule } from '../files/file-signing.module.js';
import { MembersModule } from '../members/members.module.js';
import { NotificationsModule } from '../notifications/notifications.module.js';
import { AssetsController } from './assets.controller.js';
import { AssetsService } from './assets.service.js';
import { InventoryController } from './inventory.controller.js';
import { InventoryService } from './inventory.service.js';

@Module({
  imports: [
    MembersModule,
    ChatModule,
    NotificationsModule,
    FileSigningModule,
  ],
  controllers: [InventoryController, AssetsController],
  providers: [InventoryService, AssetsService],
})
export class InventoryModule {}
