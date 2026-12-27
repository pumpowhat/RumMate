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
  Query,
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
  ApiUnauthorizedResponse,
  ApiUnprocessableEntityResponse,
} from '@nestjs/swagger';
import { ApiCursorPage } from '../../common/decorators/api-cursor-page.decorator.js';
import {
  CurrentMember,
  RequirePermission,
  RoomScoped,
} from '../../common/decorators/room.decorators.js';
import {
  Permission,
  type RoomMembership,
} from '../../common/guards/access.types.js';
import {
  CreateFundTransactionDto,
  FundDto,
  FundQueryDto,
  FundTransactionDto,
  ListFundTransactionsDto,
  UpdateFundDto,
} from './fund.dto.js';
import { FundService } from './fund.service.js';

@ApiTags('Fund')
@ApiParam({ name: 'roomId', format: 'uuid' })
@ApiUnauthorizedResponse()
@ApiForbiddenResponse({
  description: 'Not an active member, or the permission is missing',
})
@Controller('rooms/:roomId/fund')
@RoomScoped()
export class FundController {
  constructor(@Inject(FundService) private readonly fund: FundService) {}

  @Get()
  @ApiOperation({
    summary: 'Fund balance, monthly target and who contributed in a month',
  })
  @ApiOkResponse({ type: FundDto })
  @ApiBadRequestResponse({ description: 'Invalid month' })
  get(@CurrentMember() member: RoomMembership, @Query() query: FundQueryDto) {
    return this.fund.get(member, query.month);
  }

  @Patch()
  @RequirePermission(Permission.FundManage)
  @ApiOperation({ summary: 'Set the monthly contribution per member' })
  @ApiOkResponse({ type: FundDto })
  @ApiBadRequestResponse({ description: 'Invalid amount' })
  update(@CurrentMember() member: RoomMembership, @Body() dto: UpdateFundDto) {
    return this.fund.update(member, dto);
  }

  @Get('transactions')
  @ApiOperation({ summary: 'Fund history, newest first' })
  @ApiCursorPage(FundTransactionDto)
  @ApiBadRequestResponse({ description: 'Invalid filter, cursor or limit' })
  list(
    @CurrentMember() member: RoomMembership,
    @Query() query: ListFundTransactionsDto,
  ) {
    return this.fund.list(member, query);
  }

  @Post('transactions')
  @ApiOperation({
    summary: 'Contribute to the fund or spend from it',
    description:
      'With `fund.manage` the entry is CONFIRMED at once and moves the balance. Any other member can only contribute for themselves, and it stays PENDING until it is confirmed.',
  })
  @ApiCreatedResponse({ type: FundTransactionDto })
  @ApiBadRequestResponse({
    description: 'Invalid fields, or SPEND without a reason or receipt',
  })
  @ApiConflictResponse({ description: 'Spending more than the fund holds' })
  @ApiUnprocessableEntityResponse({
    description: 'Member not active, or the file is not in this room',
  })
  create(
    @CurrentMember() member: RoomMembership,
    @Body() dto: CreateFundTransactionDto,
  ) {
    return this.fund.create(member, dto);
  }

  @Post('transactions/:id/confirm')
  @HttpCode(200)
  @RequirePermission(Permission.PaymentApprove)
  @ApiParam({ name: 'id', format: 'uuid' })
  @ApiOperation({
    summary: 'Confirm a contribution of another member',
    description: 'Adds it to the balance in the same transaction.',
  })
  @ApiOkResponse({ type: FundTransactionDto })
  @ApiNotFoundResponse({ description: 'Fund transaction not found' })
  @ApiConflictResponse({ description: 'Already resolved' })
  confirm(
    @CurrentMember() member: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.fund.resolve(member, id, 'CONFIRMED');
  }

  @Post('transactions/:id/reject')
  @HttpCode(200)
  @RequirePermission(Permission.PaymentApprove)
  @ApiParam({ name: 'id', format: 'uuid' })
  @ApiOperation({ summary: 'Reject a contribution of another member' })
  @ApiOkResponse({ type: FundTransactionDto })
  @ApiNotFoundResponse({ description: 'Fund transaction not found' })
  @ApiConflictResponse({ description: 'Already resolved' })
  reject(
    @CurrentMember() member: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.fund.resolve(member, id, 'REJECTED');
  }

  @Post('transactions/:id/cancel')
  @HttpCode(200)
  @ApiParam({ name: 'id', format: 'uuid' })
  @ApiOperation({ summary: 'Cancel my pending contribution' })
  @ApiOkResponse({ type: FundTransactionDto })
  @ApiNotFoundResponse({ description: 'Fund transaction not found' })
  @ApiConflictResponse({ description: 'Already resolved' })
  cancel(
    @CurrentMember() member: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.fund.resolve(member, id, 'CANCELLED');
  }
}
