import { Controller, Get } from '@nestjs/common';
import { ApiParam, ApiTags } from '@nestjs/swagger';
import {
  CurrentMember,
  RoomScoped,
} from '../../common/decorators/room.decorators.js';
import type { RoomMembership } from '../../common/guards/access.types.js';

@ApiTags('Rooms')
@Controller('rooms/:roomId')
export class RoomsController {
  @Get('ping')
  @RoomScoped()
  @ApiParam({ name: 'roomId', format: 'uuid' })
  ping(@CurrentMember() member: RoomMembership) {
    return { roomId: member.roomId, memberId: member.id, role: member.role };
  }
}
