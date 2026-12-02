import { Controller, Get, Inject } from '@nestjs/common';
import {
  ApiBearerAuth,
  ApiOkResponse,
  ApiTags,
  ApiUnauthorizedResponse,
} from '@nestjs/swagger';
import { CurrentUser } from '../../common/decorators/auth.decorators.js';
import type { AccessUser } from '../../common/guards/access.types.js';
import { MyRoomResponseDto } from './rooms.dto.js';
import { RoomsService } from './rooms.service.js';

@ApiTags('Rooms')
@ApiBearerAuth()
@Controller('me/rooms')
export class MeRoomsController {
  constructor(@Inject(RoomsService) private readonly rooms: RoomsService) {}

  @Get()
  @ApiOkResponse({ type: [MyRoomResponseDto] })
  @ApiUnauthorizedResponse({ description: 'A valid access token is required' })
  list(@CurrentUser() user: AccessUser) {
    return this.rooms.listForUser(user.sub);
  }
}
