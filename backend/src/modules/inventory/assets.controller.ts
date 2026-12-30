import {
  Body,
  Controller,
  Delete,
  Get,
  HttpCode,
  HttpStatus,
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
  ApiNoContentResponse,
  ApiNotFoundResponse,
  ApiOkResponse,
  ApiParam,
  ApiTags,
  ApiUnauthorizedResponse,
  ApiUnprocessableEntityResponse,
} from '@nestjs/swagger';
import {
  CurrentMember,
  RoomScoped,
} from '../../common/decorators/room.decorators.js';
import {
  Permission,
  type RoomMembership,
} from '../../common/guards/access.types.js';
import {
  AssetDto,
  AssetListResponseDto,
  AssetLoanDto,
  AssetLoansResponseDto,
  CreateAssetDto,
  CreateAssetLoanDto,
  ListAssetsQueryDto,
  UpdateAssetConditionDto,
  UpdateAssetDto,
} from './assets.dto.js';
import { AssetsService } from './assets.service.js';

@ApiTags('Assets')
@ApiParam({ name: 'roomId', format: 'uuid' })
@ApiUnauthorizedResponse()
@ApiForbiddenResponse({
  description:
    'Active room membership required (and inventory.manage or asset ownership for restricted actions)',
})
@Controller('rooms/:roomId')
@RoomScoped()
export class AssetsController {
  constructor(@Inject(AssetsService) private readonly assets: AssetsService) {}

  @Get('assets')
  @ApiOkResponse({ type: AssetListResponseDto })
  @ApiBadRequestResponse({ description: 'Invalid filter query' })
  list(
    @CurrentMember() actor: RoomMembership,
    @Query() query: ListAssetsQueryDto,
  ) {
    return this.assets.list(actor, query);
  }

  @Post('assets')
  @RoomScoped(Permission.InventoryManage)
  @ApiCreatedResponse({ type: AssetDto })
  @ApiBadRequestResponse({ description: 'Invalid asset fields' })
  @ApiUnprocessableEntityResponse({
    description: 'Invalid owner member or photo file',
  })
  create(
    @CurrentMember() actor: RoomMembership,
    @Body() dto: CreateAssetDto,
  ) {
    return this.assets.create(actor, dto);
  }

  @Patch('assets/:id')
  @RoomScoped(Permission.InventoryManage)
  @ApiOkResponse({ type: AssetDto })
  @ApiBadRequestResponse({ description: 'Invalid asset update fields' })
  @ApiNotFoundResponse()
  @ApiConflictResponse({
    description: 'Cannot change owner while asset is on loan',
  })
  @ApiUnprocessableEntityResponse({
    description: 'Invalid owner member or photo file',
  })
  update(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: UpdateAssetDto,
  ) {
    return this.assets.update(actor, id, dto);
  }

  @Delete('assets/:id')
  @RoomScoped(Permission.InventoryManage)
  @HttpCode(HttpStatus.NO_CONTENT)
  @ApiNoContentResponse()
  @ApiNotFoundResponse()
  @ApiConflictResponse({
    description: 'Cannot delete an asset currently on loan',
  })
  remove(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.assets.remove(actor, id);
  }

  @Patch('assets/:id/condition')
  @ApiOkResponse({ type: AssetDto })
  @ApiBadRequestResponse({ description: 'Invalid asset condition' })
  @ApiNotFoundResponse()
  updateCondition(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: UpdateAssetConditionDto,
  ) {
    return this.assets.updateCondition(actor, id, dto);
  }

  @Post('assets/:id/loans')
  @ApiCreatedResponse({ type: AssetLoanDto })
  @ApiBadRequestResponse({ description: 'Invalid or past due date' })
  @ApiNotFoundResponse()
  @ApiConflictResponse({
    description: 'Asset already on loan or pending request already exists',
  })
  @ApiUnprocessableEntityResponse({
    description: 'Cannot borrow your own asset',
  })
  requestLoan(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: CreateAssetLoanDto,
  ) {
    return this.assets.requestLoan(actor, id, dto);
  }

  @Get('asset-loans')
  @ApiOkResponse({ type: AssetLoansResponseDto })
  listLoans(@CurrentMember() actor: RoomMembership) {
    return this.assets.listLoans(actor);
  }

  @Post('asset-loans/:id/approve')
  @HttpCode(HttpStatus.OK)
  @ApiOkResponse({ type: AssetLoanDto })
  @ApiNotFoundResponse()
  @ApiConflictResponse({
    description:
      'Asset archived, loan not pending, borrower inactive, or asset already on loan',
  })
  @ApiUnprocessableEntityResponse({
    description: 'Owner cannot borrow own asset or due date has passed',
  })
  approveLoan(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.assets.approveLoan(actor, id);
  }

  @Post('asset-loans/:id/decline')
  @HttpCode(HttpStatus.OK)
  @ApiOkResponse({ type: AssetLoanDto })
  @ApiNotFoundResponse()
  @ApiConflictResponse({ description: 'Loan request is no longer pending' })
  declineLoan(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.assets.declineLoan(actor, id);
  }

  @Post('asset-loans/:id/return')
  @HttpCode(HttpStatus.OK)
  @ApiOkResponse({ type: AssetLoanDto })
  @ApiNotFoundResponse()
  @ApiConflictResponse({ description: 'Asset is not currently borrowed' })
  returnLoan(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.assets.returnLoan(actor, id);
  }

  @Post('asset-loans/:id/confirm-return')
  @HttpCode(HttpStatus.OK)
  @ApiOkResponse({ type: AssetLoanDto })
  @ApiNotFoundResponse()
  @ApiConflictResponse({
    description: 'Return has not been reported for this loan',
  })
  confirmReturnLoan(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.assets.confirmReturnLoan(actor, id);
  }
}
