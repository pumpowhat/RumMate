import {
  Body,
  Controller,
  Delete,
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
import { ApiCursorPage } from '../../common/decorators/api-cursor-page.decorator.js';
import {
  CurrentMember,
  RoomScoped,
} from '../../common/decorators/room.decorators.js';
import { CursorPageQueryDto } from '../../common/dto/cursor-page.dto.js';
import type { RoomMembership } from '../../common/guards/access.types.js';
import {
  AnnouncementDto,
  AnnouncementReaderDto,
  CreateAnnouncementDto,
  UpdateAnnouncementDto,
} from './announcements.dto.js';
import { AnnouncementsService } from './announcements.service.js';

@ApiTags('Announcements')
@ApiParam({ name: 'roomId', format: 'uuid' })
@ApiUnauthorizedResponse()
@ApiForbiddenResponse({
  description: 'Active room membership and action permissions are required',
})
@Controller('rooms/:roomId/announcements')
@RoomScoped()
export class AnnouncementsController {
  constructor(
    @Inject(AnnouncementsService)
    private readonly announcements: AnnouncementsService,
  ) {}

  @Get()
  @ApiCursorPage(AnnouncementDto)
  @ApiBadRequestResponse({ description: 'Invalid cursor or page limit' })
  list(
    @CurrentMember() actor: RoomMembership,
    @Query() query: CursorPageQueryDto,
  ) {
    return this.announcements.list(actor, query);
  }

  @Get(':id')
  @ApiOkResponse({ type: AnnouncementDto })
  @ApiNotFoundResponse()
  get(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.announcements.get(actor, id);
  }

  @Post()
  @ApiCreatedResponse({ type: AnnouncementDto })
  @ApiBadRequestResponse({ description: 'Invalid announcement fields' })
  @ApiUnprocessableEntityResponse({
    description: 'Image must be uploaded to this room',
  })
  create(
    @CurrentMember() actor: RoomMembership,
    @Body() dto: CreateAnnouncementDto,
  ) {
    return this.announcements.create(actor, dto);
  }

  @Patch(':id')
  @ApiOkResponse({ type: AnnouncementDto })
  @ApiBadRequestResponse({ description: 'Invalid announcement fields' })
  @ApiNotFoundResponse()
  @ApiUnprocessableEntityResponse({
    description: 'Image must be uploaded to this room',
  })
  update(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: UpdateAnnouncementDto,
  ) {
    return this.announcements.update(actor, id, dto);
  }

  @Delete(':id')
  @HttpCode(204)
  @ApiNoContentResponse()
  @ApiNotFoundResponse()
  remove(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.announcements.remove(actor, id);
  }

  @Post(':id/pin')
  @HttpCode(204)
  @ApiNoContentResponse()
  @ApiNotFoundResponse()
  pin(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.announcements.setPinned(actor, id, true);
  }

  @Delete(':id/pin')
  @HttpCode(204)
  @ApiNoContentResponse()
  @ApiNotFoundResponse()
  unpin(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.announcements.setPinned(actor, id, false);
  }

  @Post(':id/read')
  @HttpCode(204)
  @ApiNoContentResponse()
  @ApiNotFoundResponse()
  markRead(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.announcements.markRead(actor, id);
  }

  @Get(':id/readers')
  @ApiOkResponse({ type: [AnnouncementReaderDto] })
  @ApiNotFoundResponse()
  readers(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.announcements.readers(actor, id);
  }
}
