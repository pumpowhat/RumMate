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
import {
  ApiBadRequestResponse,
  ApiBearerAuth,
  ApiConflictResponse,
  ApiCreatedResponse,
  ApiForbiddenResponse,
  ApiNoContentResponse,
  ApiNotFoundResponse,
  ApiOkResponse,
  ApiParam,
  ApiTags,
  ApiUnauthorizedResponse,
  ApiUnprocessableEntityResponse,
} from '@nestjs/swagger';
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
import {
  CreatedRoomResponseDto,
  CreateRoomDto,
  RoomDetailResponseDto,
  RoomResponseDto,
  UpdateRoomDto,
} from './rooms.dto.js';
import { RoomsService } from './rooms.service.js';

@ApiTags('Rooms')
@ApiUnauthorizedResponse({ description: 'A valid access token is required' })
@Controller('rooms')
export class RoomsController {
  constructor(@Inject(RoomsService) private readonly rooms: RoomsService) {}

  @Post()
  @ApiBearerAuth()
  @ApiCreatedResponse({ type: CreatedRoomResponseDto })
  @ApiBadRequestResponse({ description: 'Invalid room details' })
  create(@CurrentUser() user: AccessUser, @Body() body: CreateRoomDto) {
    return this.rooms.create(user.sub, body);
  }

  @Get(':roomId')
  @RoomScoped()
  @ApiParam({ name: 'roomId', format: 'uuid' })
  @ApiOkResponse({ type: RoomDetailResponseDto })
  @ApiForbiddenResponse({ description: 'Active room membership is required' })
  @ApiNotFoundResponse({ description: 'The room is unavailable' })
  get(@CurrentMember() member: RoomMembership) {
    return this.rooms.get(member.roomId);
  }

  @Patch(':roomId')
  @RoomScoped(Permission.RoomManage)
  @ApiParam({ name: 'roomId', format: 'uuid' })
  @ApiOkResponse({ type: RoomResponseDto })
  @ApiBadRequestResponse({ description: 'Invalid room details' })
  @ApiForbiddenResponse({
    description: 'Only the room owner may edit the room',
  })
  @ApiUnprocessableEntityResponse({
    description: 'Capacity is below the active member count',
  })
  update(@CurrentMember() member: RoomMembership, @Body() body: UpdateRoomDto) {
    return this.rooms.update(member, body);
  }

  @Delete(':roomId')
  @RoomScoped(Permission.RoomManage)
  @ApiParam({ name: 'roomId', format: 'uuid' })
  @HttpCode(204)
  @ApiNoContentResponse({ description: 'The room was archived' })
  @ApiForbiddenResponse({
    description: 'Only the room owner may archive the room',
  })
  @ApiConflictResponse({
    description: 'Other active members remain or a balance needs to be settled',
  })
  archive(@CurrentMember() member: RoomMembership) {
    return this.rooms.archive(member);
  }
}
