import {
  Body,
  Controller,
  Get,
  HttpCode,
  Inject,
  Param,
  ParseUUIDPipe,
  Patch,
  Post,
  Put,
} from '@nestjs/common';
import {
  ApiBadRequestResponse,
  ApiConflictResponse,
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
  RejectDepositDto,
  RoomDepositsDto,
  SetMemberDepositDto,
  SubmitDepositDto,
  UpdateDepositSettingsDto,
} from './deposits.dto.js';
import { DepositsService } from './deposits.service.js';

@ApiTags('Deposits')
@ApiParam({ name: 'roomId', format: 'uuid' })
@ApiForbiddenResponse({
  description: 'Not an active member, or not the owner on an owner route',
})
@Controller('rooms/:roomId/deposits')
@RoomScoped()
export class DepositsController {
  constructor(
    @Inject(DepositsService) private readonly deposits: DepositsService,
  ) {}

  @Get()
  @ApiOperation({
    summary: 'The default deposit and what each member put down',
  })
  @ApiOkResponse({ type: RoomDepositsDto })
  list(@CurrentMember() member: RoomMembership) {
    return this.deposits.list(member);
  }

  @Patch()
  @ApiOperation({ summary: 'Set the deposit asked from new members (owner)' })
  @ApiOkResponse({ type: RoomDepositsDto })
  @ApiBadRequestResponse({ description: 'Invalid amount' })
  setDefault(
    @CurrentMember() member: RoomMembership,
    @Body() dto: UpdateDepositSettingsDto,
  ) {
    return this.deposits.setDefault(member, dto.defaultAmount);
  }

  @Post('me/submit')
  @HttpCode(200)
  @ApiOperation({ summary: 'Send the transfer screenshot of my deposit' })
  @ApiOkResponse({ type: RoomDepositsDto })
  @ApiNotFoundResponse({ description: 'No deposit is asked from the caller' })
  @ApiConflictResponse({
    description: 'Already sent or paid, or the amount has changed',
  })
  @ApiUnprocessableEntityResponse({
    description: 'The file is not in this room',
  })
  submit(
    @CurrentMember() member: RoomMembership,
    @Body() dto: SubmitDepositDto,
  ) {
    return this.deposits.submit(member, dto);
  }

  @Post('me/withdraw')
  @HttpCode(200)
  @ApiOperation({ summary: 'Take back my proof before the owner reviews it' })
  @ApiOkResponse({ type: RoomDepositsDto })
  @ApiNotFoundResponse({ description: 'No deposit is asked from the caller' })
  @ApiConflictResponse({ description: 'Nothing is waiting for a review' })
  withdraw(@CurrentMember() member: RoomMembership) {
    return this.deposits.withdraw(member);
  }

  @Put(':memberId')
  @ApiParam({ name: 'memberId', format: 'uuid' })
  @ApiOperation({
    summary: 'Set how much a member puts down (owner)',
    description:
      '`amount: 0` exempts the member. `paid: true` records a deposit that was paid outside the app; such a record can still be corrected, a deposit with a confirmed proof cannot.',
  })
  @ApiOkResponse({ type: RoomDepositsDto })
  @ApiBadRequestResponse({ description: 'Invalid amount' })
  @ApiNotFoundResponse({ description: 'Not an active member of this room' })
  @ApiConflictResponse({
    description: 'A transfer waits for a review, or was confirmed',
  })
  setForMember(
    @CurrentMember() member: RoomMembership,
    @Param('memberId', ParseUUIDPipe) memberId: string,
    @Body() dto: SetMemberDepositDto,
  ) {
    return this.deposits.setForMember(member, memberId, dto);
  }

  @Post(':memberId/confirm')
  @HttpCode(200)
  @ApiParam({ name: 'memberId', format: 'uuid' })
  @ApiOperation({ summary: 'Confirm that the transfer arrived (owner)' })
  @ApiOkResponse({ type: RoomDepositsDto })
  @ApiNotFoundResponse({ description: 'No deposit is asked from this member' })
  @ApiConflictResponse({ description: 'Nothing is waiting for a review' })
  confirm(
    @CurrentMember() member: RoomMembership,
    @Param('memberId', ParseUUIDPipe) memberId: string,
  ) {
    return this.deposits.confirm(member, memberId);
  }

  @Post(':memberId/reject')
  @HttpCode(200)
  @ApiParam({ name: 'memberId', format: 'uuid' })
  @ApiOperation({ summary: 'Refuse the proof with a reason (owner)' })
  @ApiOkResponse({ type: RoomDepositsDto })
  @ApiBadRequestResponse({ description: 'reason is missing' })
  @ApiNotFoundResponse({ description: 'No deposit is asked from this member' })
  @ApiConflictResponse({ description: 'Nothing is waiting for a review' })
  reject(
    @CurrentMember() member: RoomMembership,
    @Param('memberId', ParseUUIDPipe) memberId: string,
    @Body() dto: RejectDepositDto,
  ) {
    return this.deposits.reject(member, memberId, dto.reason);
  }
}
