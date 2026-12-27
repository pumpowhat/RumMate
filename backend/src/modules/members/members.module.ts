import { Module } from '@nestjs/common';
import { ROOM_MEMBERSHIP_READER } from '../../common/guards/room-membership-reader.js';
import { MembersController } from './members.controller.js';
import { MembersService } from './members.service.js';

@Module({
  controllers: [MembersController],
  providers: [
    MembersService,
    { provide: ROOM_MEMBERSHIP_READER, useExisting: MembersService },
  ],
  exports: [
    MembersService,
    { provide: ROOM_MEMBERSHIP_READER, useExisting: MembersService },
  ],
})
export class MembersModule {}
