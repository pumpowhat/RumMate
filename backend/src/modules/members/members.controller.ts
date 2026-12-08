import {
  Body,
  Controller,
  Delete,
  Get,
  HttpCode,
  Inject,
  Param,
  ParseUUIDPipe,
  Patch,
  Post,
  Query,
} from '@nestjs/common';
import {
  ApiBadRequestResponse,
  ApiConflictResponse,
  ApiForbiddenResponse,
  ApiNoContentResponse,
  ApiNotFoundResponse,
  ApiOkResponse,
  ApiOperation,
  ApiParam,
  ApiTags,
  ApiUnauthorizedResponse,
} from '@nestjs/swagger';
import { ApiCursorPage } from '../../common/decorators/api-cursor-page.decorator.js';
import {
  CurrentMember,
  RoomScoped,
} from '../../common/decorators/room.decorators.js';
import {
  Permission,
  type RoomMembership,
} from '../../common/guards/access.types.js';
import {
  CreatedMembershipResponseDto,
  PermissionLogResponseDto,
  PermissionLogsQueryDto,
  RoomMemberResponseDto,
  TransferOwnerDto,
  TransferOwnerResponseDto,
  UpdateMemberPermissionsDto,
} from './members.dto.js';
import { MembersService } from './members.service.js';

@ApiTags('Members')
@ApiParam({ name: 'roomId', format: 'uuid' })
@ApiUnauthorizedResponse({ description: 'A valid access token is required' })
@ApiForbiddenResponse({ description: 'Active room membership is required' })
@Controller('rooms/:roomId')
export class MembersController {
  constructor(
    @Inject(MembersService) private readonly members: MembersService,
  ) {}

  @Get('members')
  @RoomScoped()
  @ApiOkResponse({ type: [RoomMemberResponseDto] })
  list(@CurrentMember() member: RoomMembership) {
    return this.members.listActiveMembers(member.roomId);
  }

  @Patch('members/:memberId/permissions')
  @RoomScoped(Permission.MemberManage)
  @ApiOperation({
    summary: 'Replace a member’s delegated permissions (owner only)',
  })
  @ApiParam({ name: 'memberId', format: 'uuid' })
  @ApiOkResponse({ type: CreatedMembershipResponseDto })
  @ApiBadRequestResponse({
    description: 'Invalid membership ID or permission keys',
  })
  @ApiForbiddenResponse({
    description: 'Only the room owner may edit permissions',
  })
  @ApiNotFoundResponse({
    description: 'No active member with this ID in the room',
  })
  @ApiConflictResponse({ description: 'Cannot change the room owner' })
  updatePermissions(
    @CurrentMember() actor: RoomMembership,
    @Param('memberId', ParseUUIDPipe) id: string,
    @Body() body: UpdateMemberPermissionsDto,
  ) {
    return this.members.updatePermissions(actor, id, body.permissions);
  }

  @Delete('members/:memberId')
  @HttpCode(204)
  @RoomScoped(Permission.MemberManage)
  @ApiOperation({ summary: 'Remove a member from the room (owner only)' })
  @ApiParam({ name: 'memberId', format: 'uuid' })
  @ApiNoContentResponse({ description: 'The membership is marked REMOVED' })
  @ApiBadRequestResponse({ description: 'Invalid membership ID' })
  @ApiForbiddenResponse({
    description: 'Only the room owner may remove members',
  })
  @ApiNotFoundResponse({
    description: 'No active member with this ID in the room',
  })
  @ApiConflictResponse({ description: 'Cannot change the room owner' })
  remove(
    @CurrentMember() actor: RoomMembership,
    @Param('memberId', ParseUUIDPipe) id: string,
  ) {
    return this.members.remove(actor, id);
  }

  @Post('owner')
  @HttpCode(200)
  @RoomScoped(Permission.MemberManage)
  @ApiOperation({
    summary: 'Transfer ownership to an active member (owner only)',
  })
  @ApiOkResponse({ type: TransferOwnerResponseDto })
  @ApiBadRequestResponse({ description: 'Invalid successor membership ID' })
  @ApiForbiddenResponse({
    description: 'Only the room owner may transfer ownership',
  })
  @ApiNotFoundResponse({
    description: 'No active member with this ID in the room',
  })
  @ApiConflictResponse({ description: 'Cannot change the room owner' })
  transferOwner(
    @CurrentMember() actor: RoomMembership,
    @Body() body: TransferOwnerDto,
  ) {
    return this.members.transferOwner(actor, body.memberId);
  }

  @Get('permission-logs')
  @RoomScoped()
  @ApiOperation({
    summary: 'List permission changes in the room, newest first',
  })
  @ApiCursorPage(PermissionLogResponseDto)
  @ApiBadRequestResponse({
    description: 'Invalid membership filter, cursor or limit',
  })
  history(
    @CurrentMember() actor: RoomMembership,
    @Query() query: PermissionLogsQueryDto,
  ) {
    return this.members.permissionHistory(actor.roomId, query);
  }
}
