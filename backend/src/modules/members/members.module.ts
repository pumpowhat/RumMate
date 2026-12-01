import { Module } from '@nestjs/common';
import {
  ROOM_MEMBERSHIP_READER,
  type RoomMembershipReader,
} from '../../common/guards/room-membership-reader.js';

const pendingSchemaReader: RoomMembershipReader = {
  // Replace this provider with the active-membership query after RUM-9 lands.
  findActiveMember: () => Promise.resolve(null),
};

@Module({
  providers: [
    { provide: ROOM_MEMBERSHIP_READER, useValue: pendingSchemaReader },
  ],
  exports: [ROOM_MEMBERSHIP_READER],
})
export class MembersModule {}
