import { Controller, Get, Inject } from '@nestjs/common';
import {
  ApiForbiddenResponse,
  ApiOkResponse,
  ApiParam,
  ApiTags,
  ApiUnauthorizedResponse,
} from '@nestjs/swagger';
import {
  CurrentMember,
  RoomScoped,
} from '../../common/decorators/room.decorators.js';
import type { RoomMembership } from '../../common/guards/access.types.js';
import { RoomMemberResponseDto } from './members.dto.js';
import { MembersService } from './members.service.js';

@ApiTags('Members')
@Controller('rooms/:roomId/members')
export class MembersController {
  constructor(
    @Inject(MembersService) private readonly members: MembersService,
  ) {}

  @Get()
  @RoomScoped()
  @ApiParam({ name: 'roomId', format: 'uuid' })
  @ApiOkResponse({ type: [RoomMemberResponseDto] })
  @ApiUnauthorizedResponse({ description: 'A valid access token is required' })
  @ApiForbiddenResponse({ description: 'Active room membership is required' })
  list(@CurrentMember() member: RoomMembership) {
    return this.members.listActiveMembers(member.roomId);
  }
}
