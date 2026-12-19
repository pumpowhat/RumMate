import {
  Body,
  Controller,
  Delete,
  Get,
  HttpCode,
  Inject,
  Param,
  ParseEnumPipe,
  ParseUUIDPipe,
  Post,
  Put,
  Query,
  UseGuards,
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
  ApiTooManyRequestsResponse,
  ApiUnauthorizedResponse,
  ApiUnprocessableEntityResponse,
} from '@nestjs/swagger';
import {
  CurrentMember,
  RequirePermission,
  RoomScoped,
} from '../../common/decorators/room.decorators.js';
import {
  Permission,
  type RoomMembership,
} from '../../common/guards/access.types.js';
import { ExpenseDetailDto } from '../expenses/dto/expense.dto.js';
import {
  CreateReadingDto,
  MeterOcrResultDto,
  PreviewReadingDto,
  PutTariffDto,
  ReadingDto,
  ReadingExpenseInput,
  ReadingHistoryDto,
  ReadingHistoryQueryDto,
  ReadingPreviewDto,
  ScanMeterReadingDto,
  TariffDto,
  TariffQueryDto,
  UTILITY_KINDS,
  type UtilityKind,
} from './utilities.dto.js';
import { MeterOcrThrottlerGuard } from './meter-ocr-throttler.guard.js';
import { UtilitiesService } from './utilities.service.js';

@ApiTags('Utilities')
@ApiParam({ name: 'roomId', format: 'uuid' })
@ApiUnauthorizedResponse()
@ApiForbiddenResponse()
@ApiBadRequestResponse()
@Controller('rooms/:roomId')
@RoomScoped()
export class UtilitiesController {
  constructor(
    @Inject(UtilitiesService) private readonly utilities: UtilitiesService,
  ) {}

  @Get('tariffs')
  @ApiOkResponse({ type: TariffDto })
  @ApiUnprocessableEntityResponse({ description: 'Tariff not set' })
  getTariff(
    @CurrentMember() member: RoomMembership,
    @Query() query: TariffQueryDto,
  ) {
    return this.utilities.getTariff(
      member.roomId,
      query.kind,
      query.periodStart,
    );
  }

  @Put('tariffs/:kind')
  @RequirePermission(Permission.RoomManage)
  @ApiParam({ name: 'kind', enum: UTILITY_KINDS })
  @ApiOkResponse({ type: TariffDto })
  @ApiConflictResponse({
    description: 'A tariff version already exists on this date',
  })
  putTariff(
    @CurrentMember() member: RoomMembership,
    @Param('kind', new ParseEnumPipe(UTILITY_KINDS)) kind: UtilityKind,
    @Body() dto: PutTariffDto,
  ) {
    return this.utilities.putTariff(member, kind, dto);
  }

  @Post('meter-readings/preview')
  @ApiCreatedResponse({ type: ReadingPreviewDto })
  @ApiUnprocessableEntityResponse({ description: 'Tariff not set' })
  preview(
    @CurrentMember() member: RoomMembership,
    @Body() dto: PreviewReadingDto,
  ) {
    return this.utilities.preview(member.roomId, dto);
  }

  @Post('meter-readings/ocr')
  @HttpCode(200)
  @UseGuards(MeterOcrThrottlerGuard)
  @ApiOkResponse({ type: MeterOcrResultDto })
  @ApiNotFoundResponse({ description: 'File not found in this room' })
  @ApiUnprocessableEntityResponse({ description: 'Meter not readable' })
  @ApiTooManyRequestsResponse({
    description: 'Too many meter scan requests (includes Retry-After header)',
  })
  scan(
    @CurrentMember() member: RoomMembership,
    @Body() dto: ScanMeterReadingDto,
  ) {
    return this.utilities.scanReading(member, dto);
  }

  @Post('meter-readings')
  @ApiCreatedResponse({ type: ReadingDto })
  @ApiConflictResponse({
    description: 'Reading already exists, or a later one does',
  })
  @ApiUnprocessableEntityResponse({
    description: 'Tariff not set or invalid meter photo',
  })
  create(
    @CurrentMember() member: RoomMembership,
    @Body() dto: CreateReadingDto,
  ) {
    return this.utilities.createReading(member, dto);
  }

  @Get('meter-readings')
  @ApiOkResponse({ type: ReadingHistoryDto })
  history(
    @CurrentMember() member: RoomMembership,
    @Query() query: ReadingHistoryQueryDto,
  ) {
    return this.utilities.history(member, query.kind);
  }

  @Delete('meter-readings/:id')
  @HttpCode(204)
  @ApiParam({ name: 'id', format: 'uuid' })
  @ApiNoContentResponse()
  @ApiNotFoundResponse()
  @ApiConflictResponse({
    description: 'The reading has an expense or is not the latest one',
  })
  deleteReading(
    @CurrentMember() member: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.utilities.deleteReading(member, id);
  }

  @Post('meter-readings/:id/expense')
  @RequirePermission(Permission.ExpenseCreate)
  @ApiParam({ name: 'id', format: 'uuid' })
  @ApiCreatedResponse({ type: ExpenseDetailDto })
  @ApiNotFoundResponse()
  @ApiConflictResponse({
    description: 'Expense already exists for this reading',
  })
  @ApiUnprocessableEntityResponse({
    description: 'Reading has zero usage or amount, or the split is invalid',
  })
  createExpense(
    @CurrentMember() member: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: ReadingExpenseInput,
  ) {
    return this.utilities.createExpense(member, id, dto);
  }
}
