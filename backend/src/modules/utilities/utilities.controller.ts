import {
  Body,
  Controller,
  Get,
  Inject,
  Param,
  ParseEnumPipe,
  ParseUUIDPipe,
  Post,
  Put,
  Query,
} from '@nestjs/common';
import {
  ApiBadRequestResponse,
  ApiConflictResponse,
  ApiCreatedResponse,
  ApiForbiddenResponse,
  ApiNotFoundResponse,
  ApiOkResponse,
  ApiParam,
  ApiTags,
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
  PreviewReadingDto,
  PutTariffDto,
  ReadingDto,
  ReadingExpenseInput,
  ReadingHistoryDto,
  ReadingHistoryQueryDto,
  ReadingPreviewDto,
  TariffDto,
  TariffQueryDto,
  UTILITY_KINDS,
  type UtilityKind,
} from './utilities.dto.js';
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

  @Post('meter-readings')
  @ApiCreatedResponse({ type: ReadingDto })
  @ApiConflictResponse({ description: 'Reading already exists' })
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
