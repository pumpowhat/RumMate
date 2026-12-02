import { Module } from '@nestjs/common';
import { MembersModule } from '../members/members.module.js';
import { MeRoomsController } from './me-rooms.controller.js';
import { RoomsController } from './rooms.controller.js';
import { RoomsService } from './rooms.service.js';

@Module({
  imports: [MembersModule],
  controllers: [RoomsController, MeRoomsController],
  providers: [RoomsService],
})
export class RoomsModule {}
