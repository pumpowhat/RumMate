import {
  Body,
  Controller,
  Get,
  HttpCode,
  Inject,
  Param,
  ParseUUIDPipe,
  Post,
  UseGuards,
} from '@nestjs/common';
import {
  ApiBadRequestResponse,
  ApiBearerAuth,
  ApiConflictResponse,
  ApiCreatedResponse,
  ApiForbiddenResponse,
  ApiNotFoundResponse,
  ApiOkResponse,
  ApiOperation,
  ApiParam,
  ApiTags,
  ApiTooManyRequestsResponse,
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
  CancelReceiptResponseDto,
  ConfirmReceiptDto,
  ConfirmReceiptResponseDto,
  ReceiptDraftDto,
  ScanReceiptDto,
} from './receipts.dto.js';
import { ReceiptScanThrottlerGuard } from './receipt-scan-throttler.guard.js';
import { ReceiptsService } from './receipts.service.js';

@ApiTags('Receipts')
@ApiParam({ name: 'roomId', format: 'uuid' })
@ApiUnauthorizedResponse()
@ApiForbiddenResponse({
  description: 'The caller lacks active room membership or expense.create',
})
@Controller('rooms/:roomId/receipts')
export class RoomReceiptsController {
  constructor(
    @Inject(ReceiptsService) private readonly receipts: ReceiptsService,
  ) {}

  @Post()
  // Placed above @RoomScoped so membership/permission checks run before rate limiting.
  @UseGuards(ReceiptScanThrottlerGuard)
  @RoomScoped(Permission.ExpenseCreate)
  @ApiOperation({
    summary: 'Scan an uploaded receipt image and create a chat draft',
  })
  @ApiCreatedResponse({ type: ReceiptDraftDto })
  @ApiBadRequestResponse({ description: 'Invalid fileId' })
  @ApiNotFoundResponse({ description: 'File not found in this room' })
  @ApiUnprocessableEntityResponse({ description: 'Receipt not readable' })
  @ApiTooManyRequestsResponse({
    description: 'Too many receipt scan requests (includes Retry-After header)',
  })
  scan(
    @CurrentMember() member: RoomMembership,
    @Body() dto: ScanReceiptDto,
  ): Promise<ReceiptDraftDto> {
    return this.receipts.scan(member, dto);
  }
}

@ApiTags('Receipts')
@ApiBearerAuth()
@ApiParam({ name: 'id', format: 'uuid' })
@ApiUnauthorizedResponse()
@ApiForbiddenResponse({
  description: 'Active room membership or sender ownership is required',
})
@ApiNotFoundResponse({ description: 'Receipt not found' })
@Controller('receipts/:id')
export class ReceiptActionsController {
  constructor(
    @Inject(ReceiptsService) private readonly receipts: ReceiptsService,
  ) {}

  @Get()
  @ApiOperation({ summary: 'Get a receipt draft or resolved receipt scan' })
  @ApiOkResponse({ type: ReceiptDraftDto })
  get(
    @CurrentUser() user: AccessUser,
    @Param('id', ParseUUIDPipe) id: string,
  ): Promise<ReceiptDraftDto> {
    return this.receipts.get(user.sub, id);
  }

  @Post('confirm')
  @HttpCode(200)
  @ApiOperation({
    summary: 'Confirm a receipt draft as a room expense',
  })
  @ApiOkResponse({ type: ConfirmReceiptResponseDto })
  @ApiBadRequestResponse({ description: 'Invalid confirmation body' })
  @ApiConflictResponse({ description: 'Receipt already resolved' })
  @ApiUnprocessableEntityResponse({
    description: 'Split rule broken or invalid purchase date',
  })
  confirm(
    @CurrentUser() user: AccessUser,
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: ConfirmReceiptDto,
  ): Promise<ConfirmReceiptResponseDto> {
    return this.receipts.confirm(user.sub, id, dto);
  }

  @Post('cancel')
  @HttpCode(200)
  @ApiOperation({
    summary: 'Cancel a receipt draft while keeping the chat message and photo',
  })
  @ApiOkResponse({ type: CancelReceiptResponseDto })
  @ApiConflictResponse({ description: 'Receipt already resolved' })
  cancel(
    @CurrentUser() user: AccessUser,
    @Param('id', ParseUUIDPipe) id: string,
  ): Promise<CancelReceiptResponseDto> {
    return this.receipts.cancel(user.sub, id);
  }
}
