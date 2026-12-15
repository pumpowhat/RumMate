import {
  Body,
  Controller,
  Delete,
  Get,
  Header,
  HttpCode,
  Inject,
  Param,
  ParseUUIDPipe,
  Post,
  Put,
  Query,
  StreamableFile,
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
  ApiOperation,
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
import type {
  AccessUser,
  RoomMembership,
} from '../../common/guards/access.types.js';
import {
  BankAccountDto,
  BankAccountInputDto,
  BankDto,
  CreatePaymentDto,
  ListPaymentsDto,
  MyBankAccountDto,
  PayeeBankAccountDto,
  PaymentDto,
  PaymentPageDto,
  RejectPaymentDto,
  VietQrQueryDto,
} from './payments.dto.js';
import { PaymentsService } from './payments.service.js';
import { VIETQR_BANKS } from './vietqr.js';

@ApiTags('Payments')
@ApiParam({ name: 'roomId', format: 'uuid' })
@ApiUnauthorizedResponse()
@ApiForbiddenResponse({ description: 'The caller is not an active member' })
@Controller('rooms/:roomId')
@RoomScoped()
export class RoomPaymentsController {
  constructor(
    @Inject(PaymentsService) private readonly payments: PaymentsService,
  ) {}

  @Post('payments')
  @ApiOperation({
    summary: 'Send a payment with a transfer screenshot',
    description:
      'Creates a PENDING payment. Balances change only when the receiver confirms it.',
  })
  @ApiCreatedResponse({ type: PaymentDto })
  @ApiBadRequestResponse({ description: 'Invalid fields or paying yourself' })
  @ApiConflictResponse({
    description: 'The rejected payment was already resent',
  })
  @ApiUnprocessableEntityResponse({
    description:
      'Receiver not active, proof not in this room, or invalid expense or resend',
  })
  create(
    @CurrentMember() member: RoomMembership,
    @Body() dto: CreatePaymentDto,
  ) {
    return this.payments.create(member, dto);
  }

  @Get('payments')
  @ApiOperation({ summary: 'Payments of the room, newest first' })
  @ApiOkResponse({ type: PaymentPageDto })
  @ApiBadRequestResponse({ description: 'Invalid filter, cursor or limit' })
  list(
    @CurrentMember() member: RoomMembership,
    @Query() query: ListPaymentsDto,
  ) {
    return this.payments.list(member, query);
  }

  @Get('members/:memberId/bank-account')
  @ApiParam({ name: 'memberId', format: 'uuid' })
  @ApiOperation({
    summary: 'Bank account to transfer money to a member',
    description:
      'For the payer to read or copy, with the message the VietQR carries.',
  })
  @ApiOkResponse({ type: PayeeBankAccountDto })
  @ApiNotFoundResponse({
    description: 'No such active member, or they have no bank account',
  })
  memberBankAccount(
    @CurrentMember() member: RoomMembership,
    @Param('memberId', ParseUUIDPipe) memberId: string,
  ) {
    return this.payments.memberBankAccount(member, memberId);
  }

  @Get('members/:memberId/vietqr')
  @Header('Cache-Control', 'private, no-store')
  @ApiParam({ name: 'memberId', format: 'uuid' })
  @ApiOperation({
    summary: 'VietQR PNG to transfer money to a member',
    description:
      'Any Vietnamese banking app reads it and fills in the bank, account, amount and a message naming the payer.',
  })
  @ApiOkResponse({
    content: { 'image/png': { schema: { type: 'string', format: 'binary' } } },
  })
  @ApiNotFoundResponse({
    description: 'No such active member, or they have no bank account',
  })
  async vietQr(
    @CurrentMember() member: RoomMembership,
    @Param('memberId', ParseUUIDPipe) memberId: string,
    @Query() query: VietQrQueryDto,
  ) {
    return new StreamableFile(
      await this.payments.vietQr(member, memberId, query.amount),
      { type: 'image/png' },
    );
  }
}

@ApiTags('Payments')
@ApiBearerAuth()
@ApiParam({ name: 'id', format: 'uuid' })
@ApiUnauthorizedResponse()
@ApiNotFoundResponse({ description: 'Payment not found' })
@Controller('payments/:id')
export class PaymentActionsController {
  constructor(
    @Inject(PaymentsService) private readonly payments: PaymentsService,
  ) {}

  @Get()
  @ApiOkResponse({ type: PaymentDto })
  @ApiForbiddenResponse({ description: 'Active room membership is required' })
  get(@CurrentUser() user: AccessUser, @Param('id', ParseUUIDPipe) id: string) {
    return this.payments.get(user.sub, id);
  }

  @Post('confirm')
  @HttpCode(200)
  @ApiOperation({
    summary: 'Confirm a payment you received',
    description: 'Moves both balances in the same transaction.',
  })
  @ApiOkResponse({ type: PaymentDto })
  @ApiForbiddenResponse({ description: 'Only the receiver can confirm' })
  @ApiConflictResponse({
    description: 'Already resolved, or a member has left the room',
  })
  confirm(
    @CurrentUser() user: AccessUser,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.payments.confirm(user.sub, id);
  }

  @Post('reject')
  @HttpCode(200)
  @ApiOperation({ summary: 'Reject a payment you received, with a reason' })
  @ApiOkResponse({ type: PaymentDto })
  @ApiBadRequestResponse({ description: 'OTHER needs a note' })
  @ApiForbiddenResponse({ description: 'Only the receiver can reject' })
  @ApiConflictResponse({ description: 'Already resolved' })
  reject(
    @CurrentUser() user: AccessUser,
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: RejectPaymentDto,
  ) {
    return this.payments.reject(user.sub, id, dto);
  }

  @Post('cancel')
  @HttpCode(200)
  @ApiOperation({ summary: 'Cancel a pending payment you sent' })
  @ApiOkResponse({ type: PaymentDto })
  @ApiForbiddenResponse({ description: 'Only the sender can cancel' })
  @ApiConflictResponse({ description: 'Already resolved' })
  cancel(
    @CurrentUser() user: AccessUser,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.payments.cancel(user.sub, id);
  }
}

@ApiTags('Payments')
@ApiBearerAuth()
@ApiUnauthorizedResponse()
@Controller()
export class BankAccountController {
  constructor(
    @Inject(PaymentsService) private readonly payments: PaymentsService,
  ) {}

  @Get('banks')
  @ApiOperation({ summary: 'Banks a member can receive VietQR transfers at' })
  @ApiOkResponse({ type: [BankDto] })
  banks(): BankDto[] {
    return VIETQR_BANKS.map(({ bin, code, name }) => ({ bin, code, name }));
  }

  @Get('me/bank-account')
  @ApiOperation({
    summary: 'My bank account for VietQR',
    description: '`account` is null when none is set.',
  })
  @ApiOkResponse({ type: MyBankAccountDto })
  bankAccount(@CurrentUser() user: AccessUser) {
    return this.payments.bankAccount(user.sub);
  }

  @Put('me/bank-account')
  @ApiOperation({ summary: 'Set my bank account for VietQR' })
  @ApiOkResponse({ type: BankAccountDto })
  @ApiBadRequestResponse({ description: 'Unknown bank or invalid account' })
  saveBankAccount(
    @CurrentUser() user: AccessUser,
    @Body() dto: BankAccountInputDto,
  ) {
    return this.payments.saveBankAccount(user.sub, dto);
  }

  @Delete('me/bank-account')
  @HttpCode(204)
  @ApiOperation({ summary: 'Remove my bank account' })
  @ApiNoContentResponse()
  removeBankAccount(@CurrentUser() user: AccessUser) {
    return this.payments.removeBankAccount(user.sub);
  }
}
