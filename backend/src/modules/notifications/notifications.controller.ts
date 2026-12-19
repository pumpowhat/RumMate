import {
  Body,
  Controller,
  Delete,
  Get,
  HttpCode,
  Inject,
  Post,
  Put,
  Query,
} from '@nestjs/common';
import {
  ApiBadRequestResponse,
  ApiBearerAuth,
  ApiForbiddenResponse,
  ApiNoContentResponse,
  ApiOkResponse,
  ApiParam,
  ApiTags,
  ApiUnauthorizedResponse,
} from '@nestjs/swagger';
import { ApiCursorPage } from '../../common/decorators/api-cursor-page.decorator.js';
import { CurrentUser } from '../../common/decorators/auth.decorators.js';
import {
  CurrentMember,
  RoomScoped,
} from '../../common/decorators/room.decorators.js';
import type {
  AccessUser,
  RoomMembership,
} from '../../common/guards/access.types.js';
import {
  BadgesDto,
  ListNotificationsDto,
  MarkReadDto,
  MarkReadResultDto,
  NotificationDto,
  RegisterDeviceDto,
} from './notifications.dto.js';
import { NotificationsService } from './notifications.service.js';

@ApiTags('Notifications')
@ApiBearerAuth()
@ApiUnauthorizedResponse()
@Controller('me')
export class MyNotificationsController {
  constructor(
    @Inject(NotificationsService)
    private readonly notifications: NotificationsService,
  ) {}

  @Put('devices')
  @HttpCode(204)
  @ApiNoContentResponse({ description: 'Token registered for this user' })
  @ApiBadRequestResponse()
  registerDevice(
    @CurrentUser() user: AccessUser,
    @Body() dto: RegisterDeviceDto,
  ) {
    return this.notifications.registerDevice(user.sub, dto.token);
  }

  @Delete('devices')
  @HttpCode(204)
  @ApiNoContentResponse({ description: 'Token removed, e.g. on sign-out' })
  @ApiBadRequestResponse()
  removeDevice(
    @CurrentUser() user: AccessUser,
    @Body() dto: RegisterDeviceDto,
  ) {
    return this.notifications.removeDevice(user.sub, dto.token);
  }

  @Get('notifications')
  @ApiCursorPage(NotificationDto)
  @ApiBadRequestResponse({ description: 'Invalid cursor or filter' })
  list(@CurrentUser() user: AccessUser, @Query() query: ListNotificationsDto) {
    return this.notifications.list(user.sub, query);
  }

  @Post('notifications/read')
  @HttpCode(200)
  @ApiOkResponse({ type: MarkReadResultDto })
  @ApiBadRequestResponse()
  markRead(@CurrentUser() user: AccessUser, @Body() dto: MarkReadDto) {
    return this.notifications.markRead(user.sub, dto);
  }
}

@ApiTags('Notifications')
@ApiParam({ name: 'roomId', format: 'uuid' })
@ApiUnauthorizedResponse()
@ApiForbiddenResponse({ description: 'Active room membership is required' })
@Controller('rooms/:roomId/badges')
@RoomScoped()
export class RoomBadgesController {
  constructor(
    @Inject(NotificationsService)
    private readonly notifications: NotificationsService,
  ) {}

  @Get()
  @ApiOkResponse({ type: BadgesDto })
  badges(@CurrentMember() member: RoomMembership) {
    return this.notifications.badges(member);
  }
}
