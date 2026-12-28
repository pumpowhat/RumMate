import {
  Body,
  Controller,
  Get,
  HttpCode,
  Inject,
  Param,
  ParseUUIDPipe,
  Post,
} from '@nestjs/common';
import {
  ApiBadRequestResponse,
  ApiConflictResponse,
  ApiCreatedResponse,
  ApiForbiddenResponse,
  ApiNotFoundResponse,
  ApiOkResponse,
  ApiOperation,
  ApiParam,
  ApiTags,
  ApiUnprocessableEntityResponse,
} from '@nestjs/swagger';
import {
  CurrentMember,
  RoomScoped,
} from '../../common/decorators/room.decorators.js';
import type { RoomMembership } from '../../common/guards/access.types.js';
import {
  CreateLeaveRequestDto,
  LeavePreviewDto,
  LeaveRequestDto,
  RejectLeaveRequestDto,
} from './leave.dto.js';
import { LeaveService } from './leave.service.js';

const requestId = new ParseUUIDPipe();

@ApiTags('Leave')
@ApiParam({ name: 'roomId', format: 'uuid' })
@ApiForbiddenResponse({ description: 'Active room membership is required' })
@Controller('rooms/:roomId')
export class LeaveController {
  constructor(@Inject(LeaveService) private readonly leave: LeaveService) {}

  @Get('leave/preview')
  @RoomScoped()
  @ApiOperation({
    summary: 'What the caller has to sort out before leaving the room',
  })
  @ApiOkResponse({ type: LeavePreviewDto })
  preview(@CurrentMember() member: RoomMembership) {
    return this.leave.preview(member);
  }

  @Get('leave-requests')
  @RoomScoped()
  @ApiOperation({ summary: 'Pending leave requests the caller has to review' })
  @ApiOkResponse({ type: [LeaveRequestDto] })
  list(@CurrentMember() member: RoomMembership) {
    return this.leave.listToReview(member);
  }

  @Post('leave-requests')
  @RoomScoped()
  @ApiOperation({
    summary: 'Ask to leave the room',
    description:
      'The balance has to be zero once every pending payment is confirmed. The owner picks who takes over; the last member needs nobody.',
  })
  @ApiCreatedResponse({ type: LeaveRequestDto })
  @ApiBadRequestResponse({ description: 'Malformed body (field details)' })
  @ApiConflictResponse({
    description: 'Already asked, or the balance or asset loans are open',
  })
  @ApiUnprocessableEntityResponse({
    description: 'The successor is missing, not allowed or not eligible',
  })
  submit(
    @CurrentMember() member: RoomMembership,
    @Body() body: CreateLeaveRequestDto,
  ) {
    return this.leave.submit(member, body);
  }

  @Post('leave-requests/:requestId/approve')
  @HttpCode(200)
  @RoomScoped()
  @ApiParam({ name: 'requestId', format: 'uuid' })
  @ApiOperation({
    summary: 'Approve a leave request (owner, or the successor of the owner)',
    description:
      'Ends the membership, hands over what the member was responsible for, pays back their part of the fund and stores the final settlement. Archives the room when the last member leaves.',
  })
  @ApiOkResponse({ type: LeaveRequestDto })
  @ApiNotFoundResponse({ description: 'No such leave request in this room' })
  @ApiConflictResponse({
    description: 'No longer pending, or the member still has open business',
  })
  approve(
    @CurrentMember() member: RoomMembership,
    @Param('requestId', requestId) id: string,
  ) {
    return this.leave.approve(member, id);
  }

  @Post('leave-requests/:requestId/reject')
  @HttpCode(200)
  @RoomScoped()
  @ApiParam({ name: 'requestId', format: 'uuid' })
  @ApiOperation({ summary: 'Reject a leave request (same reviewer)' })
  @ApiOkResponse({ type: LeaveRequestDto })
  @ApiBadRequestResponse({ description: 'rejectReason is missing' })
  @ApiNotFoundResponse({ description: 'No such leave request in this room' })
  @ApiConflictResponse({ description: 'The request is no longer pending' })
  reject(
    @CurrentMember() member: RoomMembership,
    @Param('requestId', requestId) id: string,
    @Body() body: RejectLeaveRequestDto,
  ) {
    return this.leave.reject(member, id, body.rejectReason);
  }

  @Post('leave-requests/:requestId/cancel')
  @HttpCode(200)
  @RoomScoped()
  @ApiParam({ name: 'requestId', format: 'uuid' })
  @ApiOperation({ summary: 'Withdraw your own pending leave request' })
  @ApiOkResponse({ type: LeaveRequestDto })
  @ApiNotFoundResponse({ description: 'No such leave request in this room' })
  @ApiConflictResponse({ description: 'The request is no longer pending' })
  cancel(
    @CurrentMember() member: RoomMembership,
    @Param('requestId', requestId) id: string,
  ) {
    return this.leave.cancel(member, id);
  }
}
