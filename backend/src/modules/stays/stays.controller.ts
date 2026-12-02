import { Controller, Get, Inject, Query } from '@nestjs/common';
import {
  ApiOkResponse,
  ApiOperation,
  ApiParam,
  ApiTags,
} from '@nestjs/swagger';
import {
  CurrentMember,
  RoomScoped,
} from '../../common/decorators/room.decorators.js';
import type { RoomMembership } from '../../common/guards/access.types.js';
import {
  StayCalendarQueryDto,
  StayCalendarResponseDto,
} from './dto/stays.dto.js';
import { currentLocalMonth } from './stay-days.js';
import { StaysService } from './stays.service.js';

@ApiTags('Stays')
@Controller('rooms/:roomId/stays')
export class StaysController {
  constructor(@Inject(StaysService) private readonly stays: StaysService) {}

  @Get()
  @RoomScoped()
  @ApiParam({ name: 'roomId', format: 'uuid' })
  @ApiOperation({
    summary: 'Month stay calendar of the active members',
    description:
      'Each member’s stay start, days present (approved absences excluded) and the pending or approved absences in the month.',
  })
  @ApiOkResponse({ type: StayCalendarResponseDto })
  calendar(
    @CurrentMember() member: RoomMembership,
    @Query() query: StayCalendarQueryDto,
  ): Promise<StayCalendarResponseDto> {
    return this.stays.calendar(
      member.roomId,
      query.month ?? currentLocalMonth(),
    );
  }
}
