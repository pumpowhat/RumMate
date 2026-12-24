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
import {
  ChargePeriodDto,
  CreateRecurringChargeDto,
  ListChargePeriodsDto,
  RecurringChargeDto,
  RecurringChargeListDto,
  UpdateRecurringChargeDto,
} from './recurring-charges.dto.js';
import { RecurringChargesService } from './recurring-charges.service.js';

const INVALID_SPLIT =
  'Invalid dates or split, or a payer or member who is not active';
const ENDED = 'The charge has ended';

@ApiTags('Recurring charges')
@ApiParam({ name: 'roomId', format: 'uuid' })
@ApiUnauthorizedResponse()
@ApiForbiddenResponse({
  description: 'Members can read; only the owner can change charges',
})
@Controller('rooms/:roomId/recurring-charges')
@RoomScoped()
export class RecurringChargesController {
  constructor(
    @Inject(RecurringChargesService)
    private readonly charges: RecurringChargesService,
  ) {}

  @Get()
  @ApiOkResponse({ type: RecurringChargeListDto })
  list(@CurrentMember() member: RoomMembership) {
    return this.charges.list(member);
  }

  @Get('periods')
  @ApiOkResponse({ type: [ChargePeriodDto] })
  periods(
    @CurrentMember() member: RoomMembership,
    @Query() { limit }: ListChargePeriodsDto,
  ) {
    return this.charges.periods(member, limit);
  }

  @Post()
  @RequirePermission(Permission.RoomManage)
  @ApiCreatedResponse({ type: RecurringChargeDto })
  @ApiBadRequestResponse()
  @ApiUnprocessableEntityResponse({ description: INVALID_SPLIT })
  create(
    @CurrentMember() member: RoomMembership,
    @Body() dto: CreateRecurringChargeDto,
  ) {
    return this.charges.create(member, dto);
  }

  @Patch(':id')
  @RequirePermission(Permission.RoomManage)
  @ApiParam({ name: 'id', format: 'uuid' })
  @ApiOkResponse({ type: RecurringChargeDto })
  @ApiBadRequestResponse()
  @ApiNotFoundResponse()
  @ApiConflictResponse({
    description: `${ENDED}, or a new cycle after the first period`,
  })
  @ApiUnprocessableEntityResponse({ description: INVALID_SPLIT })
  update(
    @CurrentMember() member: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: UpdateRecurringChargeDto,
  ) {
    return this.charges.update(member, id, dto);
  }

  @Post(':id/pause')
  @HttpCode(200)
  @RequirePermission(Permission.RoomManage)
  @ApiParam({ name: 'id', format: 'uuid' })
  @ApiOkResponse({ type: RecurringChargeDto })
  @ApiNotFoundResponse()
  @ApiConflictResponse({ description: ENDED })
  pause(
    @CurrentMember() member: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.charges.pause(member, id);
  }

  @Post(':id/resume')
  @HttpCode(200)
  @RequirePermission(Permission.RoomManage)
  @ApiParam({ name: 'id', format: 'uuid' })
  @ApiOkResponse({ type: RecurringChargeDto })
  @ApiNotFoundResponse()
  @ApiConflictResponse({ description: ENDED })
  @ApiUnprocessableEntityResponse({ description: INVALID_SPLIT })
  resume(
    @CurrentMember() member: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.charges.resume(member, id);
  }

  @Post(':id/end')
  @HttpCode(200)
  @RequirePermission(Permission.RoomManage)
  @ApiParam({ name: 'id', format: 'uuid' })
  @ApiOkResponse({ type: RecurringChargeDto })
  @ApiNotFoundResponse()
  @ApiConflictResponse({ description: ENDED })
  end(
    @CurrentMember() member: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.charges.end(member, id);
  }
}
