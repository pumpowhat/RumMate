import { Module } from '@nestjs/common';
import { MembersModule } from '../members/members.module.js';
import { RoomsController } from './rooms.controller.js';

@Module({ imports: [MembersModule], controllers: [RoomsController] })
export class RoomsModule {}
