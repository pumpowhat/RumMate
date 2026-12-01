import {
  Body,
  Controller,
  Delete,
  Get,
  HttpCode,
  Inject,
  Patch,
  Post,
} from '@nestjs/common';
import { ApiBearerAuth, ApiParam, ApiTags } from '@nestjs/swagger';
import { CurrentUser } from '../../common/decorators/auth.decorators.js';
import {
  CurrentMember,
  RoomScoped,
} from '../../common/decorators/room.decorators.js';
import {
  Permission,
  type AccessUser,
  type RoomMembership,
} from '../../common/guards/access.types.js';
import { CreateRoomDto, UpdateRoomDto } from './rooms.dto.js';
import { RoomsService } from './rooms.service.js';

@ApiTags('Rooms')
@Controller('rooms')
export class RoomsController {
  constructor(@Inject(RoomsService) private readonly rooms: RoomsService) {}

  @Post()
  @ApiBearerAuth()
  create(@CurrentUser() user: AccessUser, @Body() body: CreateRoomDto) {
    return this.rooms.create(user.sub, body);
  }

  @Get(':roomId')
  @RoomScoped()
  @ApiParam({ name: 'roomId', format: 'uuid' })
  get(@CurrentMember() member: RoomMembership) {
    return this.rooms.get(member.roomId);
  }

  @Patch(':roomId')
  @RoomScoped(Permission.RoomManage)
  @ApiParam({ name: 'roomId', format: 'uuid' })
  update(@CurrentMember() member: RoomMembership, @Body() body: UpdateRoomDto) {
    return this.rooms.update(member, body);
  }

  @Delete(':roomId')
  @RoomScoped(Permission.RoomManage)
  @ApiParam({ name: 'roomId', format: 'uuid' })
  @HttpCode(204)
  archive(@CurrentMember() member: RoomMembership) {
    return this.rooms.archive(member);
  }

  @Get(':roomId/ping')
  @RoomScoped()
  @ApiParam({ name: 'roomId', format: 'uuid' })
  ping(@CurrentMember() member: RoomMembership) {
    return { roomId: member.roomId, memberId: member.id, role: member.role };
  }
}
