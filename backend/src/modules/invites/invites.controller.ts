import {
  Body,
  Controller,
  Get,
  Header,
  HttpCode,
  Inject,
  Param,
  ParseUUIDPipe,
  Post,
  Query,
  StreamableFile,
} from '@nestjs/common';
import {
  ApiBadRequestResponse,
  ApiBearerAuth,
  ApiBody,
  ApiConflictResponse,
  ApiCreatedResponse,
  ApiForbiddenResponse,
  ApiGoneResponse,
  ApiNotFoundResponse,
  ApiOkResponse,
  ApiOperation,
  ApiParam,
  ApiTags,
  ApiUnauthorizedResponse,
} from '@nestjs/swagger';
import { ApiCursorPage } from '../../common/decorators/api-cursor-page.decorator.js';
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
  CreateInviteDto,
  InviteResponseDto,
  JoinRequestResponseDto,
  ListJoinRequestsQueryDto,
  PendingJoinRequestDto,
  RejectJoinRequestDto,
  SubmitJoinRequestDto,
} from './invites.dto.js';
import { InvitesService } from './invites.service.js';
import { JoinRequestsService } from './join-requests.service.js';

@ApiTags('Invites')
@ApiParam({ name: 'roomId', format: 'uuid' })
@ApiUnauthorizedResponse()
@ApiForbiddenResponse({
  description: 'The caller lacks the required room access',
})
@Controller('rooms/:roomId/invites')
export class RoomInvitesController {
  constructor(
    @Inject(InvitesService) private readonly invites: InvitesService,
  ) {}

  @Post()
  @RoomScoped(Permission.MemberApprove)
  @ApiOperation({
    summary: 'Create or refresh a room invite',
    description:
      'Requires member.approve. Revokes the previous code and issues a replacement valid for 24 hours.',
  })
  @ApiBody({ type: CreateInviteDto, required: false })
  @ApiCreatedResponse({ type: InviteResponseDto })
  @ApiBadRequestResponse({
    description: 'maxUses must be a positive integer if supplied',
  })
  create(
    @CurrentMember() member: RoomMembership,
    @Body() dto: CreateInviteDto,
  ) {
    return this.invites.create(member, dto?.maxUses);
  }

  @Get('current')
  @RoomScoped()
  @ApiOperation({ summary: 'Get the room’s current usable invite' })
  @ApiOkResponse({ type: InviteResponseDto })
  @ApiNotFoundResponse({
    description: 'No unexpired invite with uses remaining',
  })
  current(@CurrentMember() member: RoomMembership) {
    return this.invites.current(member.roomId);
  }
}

@ApiTags('Invites')
@ApiBearerAuth()
@ApiUnauthorizedResponse()
@ApiParam({ name: 'code', example: 'RUM-ABCD-EFGH-JKMN' })
@Controller('invites/:code')
export class InviteCodesController {
  constructor(
    @Inject(InvitesService) private readonly invites: InvitesService,
    @Inject(JoinRequestsService) private readonly requests: JoinRequestsService,
  ) {}

  @Get('qr')
  @Header('Cache-Control', 'private, no-store')
  @ApiOperation({ summary: 'Download the PNG QR code for a room invite' })
  @ApiOkResponse({
    content: { 'image/png': { schema: { type: 'string', format: 'binary' } } },
  })
  @ApiForbiddenResponse({
    description: 'Active membership in this room is required',
  })
  @ApiNotFoundResponse({ description: 'Invite code not found' })
  @ApiGoneResponse({ description: 'Invite code is no longer valid' })
  async qr(@CurrentUser() user: AccessUser, @Param('code') code: string) {
    return new StreamableFile(await this.invites.qr(user.sub, code), {
      type: 'image/png',
    });
  }

  @Post('join')
  @ApiOperation({
    summary: 'Request to join a room using an invite',
    description:
      'A request expires after seven days. Each new request uses one invite use, even if it is later rejected or expires. An existing unexpired pending request is returned without using another invite use.',
  })
  @ApiCreatedResponse({ type: JoinRequestResponseDto })
  @ApiBadRequestResponse({ description: 'source must be QR or CODE' })
  @ApiNotFoundResponse({ description: 'Invite code not found' })
  @ApiGoneResponse({ description: 'Invite code is no longer valid' })
  @ApiConflictResponse({
    description: 'The room is full or the caller is already a member',
  })
  submit(
    @CurrentUser() user: AccessUser,
    @Param('code') code: string,
    @Body() dto: SubmitJoinRequestDto,
  ) {
    return this.requests.submit(user.sub, code, dto.source);
  }
}

@ApiTags('Invites')
@ApiParam({ name: 'roomId', format: 'uuid' })
@ApiUnauthorizedResponse()
@ApiForbiddenResponse({
  description: 'Active room membership with member.approve is required',
})
@Controller('rooms/:roomId/join-requests')
export class JoinRequestsController {
  constructor(
    @Inject(JoinRequestsService) private readonly requests: JoinRequestsService,
  ) {}

  @Get()
  @RoomScoped(Permission.MemberApprove)
  @ApiOperation({
    summary: 'List the room’s pending join requests, newest first',
  })
  @ApiCursorPage(PendingJoinRequestDto)
  @ApiBadRequestResponse({ description: 'Invalid status, cursor or limit' })
  list(
    @CurrentMember() member: RoomMembership,
    @Query() query: ListJoinRequestsQueryDto,
  ) {
    return this.requests.list(member.roomId, query);
  }

  @Post(':id/approve')
  @HttpCode(200)
  @RoomScoped(Permission.MemberApprove)
  @ApiOperation({
    summary: 'Approve a pending join request and create the membership',
  })
  @ApiParam({ name: 'id', format: 'uuid' })
  @ApiOkResponse({ type: JoinRequestResponseDto })
  @ApiBadRequestResponse({ description: 'Invalid request ID' })
  @ApiNotFoundResponse({ description: 'Join request not found in this room' })
  @ApiConflictResponse({
    description:
      'The request is no longer pending, the room is full or the applicant already joined',
  })
  approve(
    @CurrentMember() member: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.requests.approve(member, id);
  }

  @Post(':id/reject')
  @HttpCode(200)
  @RoomScoped(Permission.MemberApprove)
  @ApiOperation({ summary: 'Reject a pending join request with a reason' })
  @ApiParam({ name: 'id', format: 'uuid' })
  @ApiOkResponse({ type: JoinRequestResponseDto })
  @ApiBadRequestResponse({
    description: 'Invalid request ID or missing reason',
  })
  @ApiNotFoundResponse({ description: 'Join request not found in this room' })
  @ApiConflictResponse({ description: 'Join request is no longer pending' })
  reject(
    @CurrentMember() member: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: RejectJoinRequestDto,
  ) {
    return this.requests.reject(member, id, dto.reason);
  }
}
