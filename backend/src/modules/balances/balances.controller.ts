import {
  Controller,
  Get,
  Inject,
  Param,
  ParseUUIDPipe,
  Query,
} from '@nestjs/common';
import {
  ApiBadRequestResponse,
  ApiForbiddenResponse,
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
import { CursorPageQueryDto } from '../../common/dto/cursor-page.dto.js';
import type { RoomMembership } from '../../common/guards/access.types.js';
import { BalancesService } from './balances.service.js';
import {
  BalanceEntryDto,
  BalancesDto,
  SettlementDto,
  SettleUpDto,
} from './dto/balance.dto.js';

@ApiTags('Balances')
@ApiParam({ name: 'roomId', format: 'uuid' })
@ApiUnauthorizedResponse()
@ApiForbiddenResponse({ description: 'The caller is not an active member' })
@Controller('rooms/:roomId')
export class BalancesController {
  constructor(
    @Inject(BalancesService) private readonly balances: BalancesService,
  ) {}

  @Get('balances')
  @RoomScoped()
  @ApiOperation({
    summary: 'Net balance of every member',
    description:
      'Positive: the room owes the member; negative: they owe. The balances add up to 0. ' +
      'They change only in the transaction that records an expense or confirms a payment.',
  })
  @ApiOkResponse({ type: BalancesDto })
  list(@CurrentMember() member: RoomMembership) {
    return this.balances.list(member);
  }

  @Get('balances/settle-up')
  @RoomScoped()
  @ApiOperation({
    summary: 'Suggested transfers to settle the room',
    description:
      'Greedy minimum transfers (README §7.4): the largest debtor pays the largest creditor ' +
      'until every balance is 0, at most n − 1 transfers.',
  })
  @ApiOkResponse({ type: SettleUpDto })
  settleUp(@CurrentMember() member: RoomMembership) {
    return this.balances.settleUp(member);
  }

  @Get('balances/:memberId/details')
  @RoomScoped()
  @ApiOperation({
    summary: 'The entries behind a member’s balance',
    description:
      'Rebuilt from the ledger, newest first: live expenses the member paid or shares in, and ' +
      'confirmed payments they sent or received. The effects add up to their balance.',
  })
  @ApiParam({ name: 'memberId', format: 'uuid' })
  @ApiCursorPage(BalanceEntryDto)
  @ApiBadRequestResponse({ description: 'Invalid cursor or limit' })
  @ApiNotFoundResponse({ description: 'No such member in this room' })
  details(
    @CurrentMember() member: RoomMembership,
    @Param('memberId', ParseUUIDPipe) memberId: string,
    @Query() query: CursorPageQueryDto,
  ) {
    return this.balances.entries(member, memberId, query);
  }

  @Get('settlements')
  @RoomScoped()
  @ApiOperation({
    summary: 'Saved reconciliations, newest first',
    description:
      'Immutable snapshots: one PERIOD record per month (saved at 00:30 on the 1st) and the ' +
      'LEAVE record of each member who left.',
  })
  @ApiCursorPage(SettlementDto)
  @ApiBadRequestResponse({ description: 'Invalid cursor or limit' })
  settlements(
    @CurrentMember() member: RoomMembership,
    @Query() query: CursorPageQueryDto,
  ) {
    return this.balances.settlementHistory(member.roomId, query);
  }
}
