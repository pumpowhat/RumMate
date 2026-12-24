import {
  Body,
  Controller,
  Get,
  HttpCode,
  Inject,
  Param,
  ParseUUIDPipe,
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
  ApiUnprocessableEntityResponse,
} from '@nestjs/swagger';
import { ApiCursorPage } from '../../common/decorators/api-cursor-page.decorator.js';
import {
  CurrentMember,
  RoomScoped,
} from '../../common/decorators/room.decorators.js';
import type { RoomMembership } from '../../common/guards/access.types.js';
import { AbsencesService } from './absences.service.js';
import {
  AbsenceResponseDto,
  CreateAbsenceDto,
  CreatedAbsenceDto,
  ListAbsencesQueryDto,
  RejectAbsenceDto,
} from './dto/stays.dto.js';

const absenceId = new ParseUUIDPipe();

@ApiTags('Stays')
@ApiParam({ name: 'roomId', format: 'uuid' })
@ApiForbiddenResponse({ description: 'Active room membership is required' })
@Controller('rooms/:roomId/absences')
export class AbsencesController {
  constructor(
    @Inject(AbsencesService) private readonly absences: AbsencesService,
  ) {}

  @Post()
  @RoomScoped()
  @ApiOperation({
    summary: 'Request an absence',
    description:
      'Dates are inclusive local dates (Asia/Ho_Chi_Minh). The owner’s own absence is approved at once; others wait for the owner.',
  })
  @ApiCreatedResponse({ type: CreatedAbsenceDto })
  @ApiBadRequestResponse({ description: 'Malformed body (field details)' })
  @ApiConflictResponse({
    description: 'Overlaps another pending or approved absence',
  })
  @ApiUnprocessableEntityResponse({
    description:
      'endDate before startDate, longer than 366 days, or starting before the move-in date',
  })
  create(
    @CurrentMember() member: RoomMembership,
    @Body() body: CreateAbsenceDto,
  ) {
    return this.absences.create(member, body);
  }

  @Get()
  @RoomScoped()
  @ApiOperation({
    summary: 'List absence requests, newest first',
    description: 'Use status=PENDING for the owner’s review list.',
  })
  @ApiCursorPage(AbsenceResponseDto)
  list(
    @CurrentMember() member: RoomMembership,
    @Query() query: ListAbsencesQueryDto,
  ) {
    return this.absences.list(member.roomId, query);
  }

  @Post(':absenceId/approve')
  @HttpCode(200)
  @RoomScoped()
  @ApiParam({ name: 'absenceId', format: 'uuid' })
  @ApiOperation({ summary: 'Approve a pending absence (owner only)' })
  @ApiOkResponse({ type: AbsenceResponseDto })
  @ApiNotFoundResponse({ description: 'No such absence in this room' })
  @ApiConflictResponse({ description: 'The absence is no longer pending' })
  approve(
    @CurrentMember() member: RoomMembership,
    @Param('absenceId', absenceId) id: string,
  ) {
    return this.absences.approve(member, id);
  }

  @Post(':absenceId/reject')
  @HttpCode(200)
  @RoomScoped()
  @ApiParam({ name: 'absenceId', format: 'uuid' })
  @ApiOperation({ summary: 'Reject a pending absence (owner only)' })
  @ApiOkResponse({ type: AbsenceResponseDto })
  @ApiBadRequestResponse({ description: 'rejectReason is missing' })
  @ApiNotFoundResponse({ description: 'No such absence in this room' })
  @ApiConflictResponse({ description: 'The absence is no longer pending' })
  reject(
    @CurrentMember() member: RoomMembership,
    @Param('absenceId', absenceId) id: string,
    @Body() body: RejectAbsenceDto,
  ) {
    return this.absences.reject(member, id, body.rejectReason);
  }

  @Post(':absenceId/cancel')
  @HttpCode(200)
  @RoomScoped()
  @ApiParam({ name: 'absenceId', format: 'uuid' })
  @ApiOperation({ summary: 'Withdraw your own pending absence' })
  @ApiOkResponse({ type: AbsenceResponseDto })
  @ApiNotFoundResponse({ description: 'No such absence in this room' })
  @ApiConflictResponse({ description: 'The absence is no longer pending' })
  cancel(
    @CurrentMember() member: RoomMembership,
    @Param('absenceId', absenceId) id: string,
  ) {
    return this.absences.cancel(member, id);
  }
}
