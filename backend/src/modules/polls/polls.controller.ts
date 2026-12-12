import {
  Body,
  Controller,
  Delete,
  Get,
  HttpCode,
  Inject,
  Param,
  ParseUUIDPipe,
  Post,
  Put,
  Query,
} from '@nestjs/common';
import {
  ApiCreatedResponse,
  ApiOkResponse,
  ApiParam,
  ApiTags,
} from '@nestjs/swagger';
import { ApiCursorPage } from '../../common/decorators/api-cursor-page.decorator.js';
import {
  CurrentMember,
  RoomScoped,
} from '../../common/decorators/room.decorators.js';
import { CursorPageQueryDto } from '../../common/dto/cursor-page.dto.js';
import type { RoomMembership } from '../../common/guards/access.types.js';
import {
  CreatePollDto,
  PollDetailDto,
  PollSummaryDto,
  VoteDto,
} from './polls.dto.js';
import { PollsService } from './polls.service.js';

@ApiTags('Polls')
@ApiParam({ name: 'roomId', format: 'uuid' })
@RoomScoped()
@Controller('rooms/:roomId/polls')
export class PollsController {
  constructor(@Inject(PollsService) private readonly polls: PollsService) {}

  @Get()
  @ApiCursorPage(PollSummaryDto)
  list(
    @CurrentMember() member: RoomMembership,
    @Query() query: CursorPageQueryDto,
  ) {
    return this.polls.list(member.roomId, query);
  }

  @Post()
  @ApiCreatedResponse({ type: PollDetailDto })
  create(@CurrentMember() member: RoomMembership, @Body() dto: CreatePollDto) {
    return this.polls.create(member, dto);
  }

  @Get(':id')
  @ApiOkResponse({ type: PollDetailDto })
  detail(
    @CurrentMember() member: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.polls.detail(member, id);
  }

  @Put(':id/votes')
  @ApiOkResponse({ type: PollDetailDto })
  vote(
    @CurrentMember() member: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: VoteDto,
  ) {
    return this.polls.replaceVote(
      member,
      id,
      dto.optionIds.map((option) => option.toLowerCase()),
    );
  }

  @Delete(':id/votes')
  @ApiOkResponse({ type: PollDetailDto })
  withdraw(
    @CurrentMember() member: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.polls.replaceVote(member, id, []);
  }

  @Post(':id/close')
  @HttpCode(200)
  @ApiOkResponse({ type: PollDetailDto })
  close(
    @CurrentMember() member: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.polls.close(member, id);
  }
}
