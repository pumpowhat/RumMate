import { Controller, Get, Inject, Query } from '@nestjs/common';
import {
  ApiBadRequestResponse,
  ApiForbiddenResponse,
  ApiOkResponse,
  ApiOperation,
  ApiParam,
  ApiTags,
  ApiUnauthorizedResponse,
} from '@nestjs/swagger';
import {
  CurrentMember,
  RoomScoped,
} from '../../common/decorators/room.decorators.js';
import type { RoomMembership } from '../../common/guards/access.types.js';
import { ReportSummaryDto, ReportSummaryQueryDto } from './reports.dto.js';
import { ReportsService } from './reports.service.js';

@ApiTags('Reports')
@ApiParam({ name: 'roomId', format: 'uuid' })
@ApiUnauthorizedResponse()
@ApiForbiddenResponse({ description: 'Active room membership required' })
@Controller('rooms/:roomId/reports')
@RoomScoped()
export class ReportsController {
  constructor(@Inject(ReportsService) private readonly reports: ReportsService) {}

  @Get('summary')
  @ApiOperation({
    summary: 'Financial spending summary by category, member and trend',
    description:
      'Aggregates live room expenses and splits in Asia/Ho_Chi_Minh for the week (Mon–Sun), month or year containing `date`.',
  })
  @ApiOkResponse({ type: ReportSummaryDto })
  @ApiBadRequestResponse({ description: 'Invalid period or date query' })
  summary(
    @CurrentMember() member: RoomMembership,
    @Query() query: ReportSummaryQueryDto,
  ) {
    return this.reports.summary(member, query);
  }
}
