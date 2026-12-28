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
import type { RoomMembership } from '../../common/guards/access.types.js';
import {
  CreateEventDto,
  EventDetailDto,
  ListEventsQueryDto,
  ListEventsResponseDto,
  UpdateEventDto,
} from './events.dto.js';
import { EventsService } from './events.service.js';

@ApiTags('Events')
@ApiParam({ name: 'roomId', format: 'uuid' })
@ApiUnauthorizedResponse()
@ApiForbiddenResponse({
  description: 'Active room membership (and creator/owner for edits) required',
})
@Controller('rooms/:roomId/events')
@RoomScoped()
export class EventsController {
  constructor(@Inject(EventsService) private readonly events: EventsService) {}

  @Get()
  @ApiOkResponse({ type: ListEventsResponseDto })
  @ApiBadRequestResponse({ description: 'Invalid month query' })
  list(
    @CurrentMember() actor: RoomMembership,
    @Query() query: ListEventsQueryDto,
  ) {
    return this.events.list(actor, query);
  }

  @Get(':id')
  @ApiOkResponse({ type: EventDetailDto })
  @ApiNotFoundResponse()
  get(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.events.get(actor, id);
  }

  @Post()
  @ApiCreatedResponse({ type: EventDetailDto })
  @ApiBadRequestResponse({ description: 'Invalid event fields' })
  @ApiUnprocessableEntityResponse({
    description: 'All participants must be active members of this room',
  })
  create(@CurrentMember() actor: RoomMembership, @Body() dto: CreateEventDto) {
    return this.events.create(actor, dto);
  }

  @Patch(':id')
  @ApiOkResponse({ type: EventDetailDto })
  @ApiBadRequestResponse({ description: 'Invalid event update fields' })
  @ApiNotFoundResponse()
  @ApiUnprocessableEntityResponse({
    description: 'All newly added participants must be active room members',
  })
  update(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: UpdateEventDto,
  ) {
    return this.events.update(actor, id, dto);
  }

  @Delete(':id')
  @HttpCode(HttpStatus.NO_CONTENT)
  @ApiNoContentResponse()
  @ApiNotFoundResponse()
  remove(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.events.remove(actor, id);
  }

  @Post(':id/join')
  @HttpCode(HttpStatus.OK)
  @ApiOkResponse({ type: EventDetailDto })
  @ApiNotFoundResponse()
  join(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.events.join(actor, id);
  }

  @Delete(':id/join')
  @HttpCode(HttpStatus.OK)
  @ApiOkResponse({ type: EventDetailDto })
  @ApiNotFoundResponse()
  leave(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.events.leave(actor, id);
  }
}
