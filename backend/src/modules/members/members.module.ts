import { Module } from '@nestjs/common';
import { ROOM_MEMBERSHIP_READER } from '../../common/guards/room-membership-reader.js';
import { MembersService } from './members.service.js';

@Module({
  providers: [{ provide: ROOM_MEMBERSHIP_READER, useClass: MembersService }],
  exports: [ROOM_MEMBERSHIP_READER],
})
export class MembersModule {}
